package com.huanchengfly.tieba.post.shield

import com.huanchengfly.tieba.post.utils.AccountUtil
import com.huanchengfly.tieba.post.utils.ClientUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONObject
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.Charset
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

class ShieldRateLimitException(message: String) : Exception(message)

data class ShieldInspectResult(
    val canonicalUserKey: String,
    val resolvedPortrait: String,
    val resolvedUid: Long,
    val globalProfile: UserGlobalProfile?,
    val forumRelation: UserForumRelation?
)

object CsShieldInspector {
    private const val PC_SALT = "36770b1f34c9bbf2e7d1a99d2b82fa9e"
    private const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    private val GB18030_CHARSET: Charset = runCatching { Charset.forName("GB18030") }.getOrDefault(Charsets.UTF_8)
    private val COOKIE_META_ATTRS = setOf("path", "max-age", "expires", "domain", "httponly", "secure", "samesite")

    private val knownFids = ConcurrentHashMap<String, Long>().apply {
        put("cs赛事", 27987014L)
    }

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .writeTimeout(10, TimeUnit.SECONDS)
            .build()
    }

    fun md5LowerHex(input: String): String {
        val digest = MessageDigest.getInstance("MD5").digest(input.toByteArray(Charsets.UTF_8))
        val sb = StringBuilder(32)
        for (b in digest) {
            val v = b.toInt() and 0xFF
            if (v < 16) sb.append('0')
            sb.append(v.toString(16))
        }
        return sb.toString()
    }

    private fun buildCookieHeader(): String? {
        val cookieMap = LinkedHashMap<String, String>()
        val rawCookie = AccountUtil.getCookie()
        if (!rawCookie.isNullOrBlank()) {
            for (part in rawCookie.split(";")) {
                val trimmed = part.trim()
                if (trimmed.isEmpty()) continue
                val eq = trimmed.indexOf('=')
                if (eq <= 0) continue
                val key = trimmed.substring(0, eq).trim()
                val valStr = trimmed.substring(eq + 1).trim()
                if (key.lowercase() in COOKIE_META_ATTRS || valStr.isEmpty()) continue
                cookieMap[key] = valStr
            }
        }
        val bduss = AccountUtil.getBduss()
        if (!bduss.isNullOrBlank() && cookieMap.keys.none { it.equals("BDUSS", ignoreCase = true) }) {
            cookieMap["BDUSS"] = bduss
        }
        val stoken = AccountUtil.getSToken()
        if (!stoken.isNullOrBlank() && cookieMap.keys.none { it.equals("STOKEN", ignoreCase = true) }) {
            cookieMap["STOKEN"] = stoken
        }
        val baiduId = ClientUtils.baiduId
        if (!baiduId.isNullOrBlank() && cookieMap.keys.none { it.equals("BAIDUID", ignoreCase = true) }) {
            cookieMap["BAIDUID"] = baiduId
        }
        if (cookieMap.isEmpty()) return null
        return cookieMap.entries.joinToString("; ") { "${it.key}=${it.value}" }
    }

    private fun isRateLimitedResponse(resp: Response, bodyText: String?): Boolean {
        if (resp.code == 429 || resp.code == 403) return true
        if (resp.request.url.host.contains("wappass.baidu.com", ignoreCase = true)) return true
        if (resp.priorResponse?.header("Location")?.contains("wappass.baidu.com", ignoreCase = true) == true) return true
        if (bodyText != null && (bodyText.contains("百度安全验证") || bodyText.contains("wappass.baidu.com/static/captcha"))) {
            return true
        }
        return false
    }

    private fun decodeResponseBytes(resp: Response): String {
        val bytes = resp.body?.bytes() ?: return ""
        if (bytes.isEmpty()) return ""
        val declaredCharset = resp.body?.contentType()?.charset()
        if (declaredCharset != null) {
            val decoded = String(bytes, declaredCharset)
            if (!decoded.contains('\uFFFD')) return decoded
        }
        val utf8 = String(bytes, Charsets.UTF_8)
        return if (utf8.contains('\uFFFD')) String(bytes, GB18030_CHARSET) else utf8
    }

    suspend fun resolveForumId(barName: String, hintFid: Long = 0L): Long = withContext(Dispatchers.IO) {
        val nb = CsShieldRuleEngine.normalizeBarName(barName)
        if (nb.isEmpty()) return@withContext hintFid
        if (hintFid > 0L) {
            knownFids[nb] = hintFid
            return@withContext hintFid
        }
        knownFids[nb]?.let { return@withContext it }
        runCatching {
            val encoded = URLEncoder.encode(nb, "UTF-8")
            val req = Request.Builder()
                .url("https://tieba.baidu.com/f/commit/share/fnameShareApi?fname=$encoded&ie=utf-8")
                .header("User-Agent", USER_AGENT)
                .get()
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use 0L
                val body = decodeResponseBytes(resp)
                val fid = JSONObject(body).optJSONObject("data")?.optLong("fid", 0L) ?: 0L
                if (fid > 0L) {
                    knownFids[nb] = fid
                }
                fid
            }
        }.getOrDefault(0L)
    }

    private fun postTiebacSigned(path: String, pairs: List<Pair<String, String>>): JSONObject? {
        val data = (pairs + ("_client_type" to "20")).sortedBy { it.first }
        val raw = data.joinToString(separator = "") { "${it.first}=${it.second}" } + PC_SALT
        val sign = md5LowerHex(raw)

        val formBuilder = FormBody.Builder(Charsets.UTF_8)
        for ((k, v) in data) {
            formBuilder.add(k, v)
        }
        formBuilder.add("sign", sign)

        val reqBuilder = Request.Builder()
            .url("https://tiebac.baidu.com$path")
            .header("User-Agent", USER_AGENT)
            .post(formBuilder.build())
        buildCookieHeader()?.let { reqBuilder.header("Cookie", it) }

        val call = httpClient.newCall(reqBuilder.build())
        return call.execute().use { resp ->
            val text = decodeResponseBytes(resp)
            if (isRateLimitedResponse(resp, text)) {
                throw ShieldRateLimitException("HTTP ${resp.code} / 安全验证拦截: $path")
            }
            if (!resp.isSuccessful || text.isBlank()) return@use null
            val obj = runCatching { JSONObject(text) }.getOrNull() ?: return@use null
            val errCode = obj.optInt("error_code", obj.optInt("no", 0))
            if (errCode != 0) return@use null
            obj
        }
    }

    private fun getWebText(url: String): String? {
        val reqBuilder = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .get()
        buildCookieHeader()?.let { reqBuilder.header("Cookie", it) }

        return httpClient.newCall(reqBuilder.build()).execute().use { resp ->
            val text = decodeResponseBytes(resp)
            if (isRateLimitedResponse(resp, text)) {
                throw ShieldRateLimitException("HTTP ${resp.code} / 安全验证拦截: $url")
            }
            if (!resp.isSuccessful || text.isBlank()) return@use null
            text
        }
    }

    private data class CardResult(
        val uid: Long,
        val isFollow: Boolean?,
        val followDays: Int?,
        val signDays: Int?,
        val level: Int?,
        val relationValid: Boolean
    )

    private fun queryInBarRelation(fid: Long, portrait: String): CardResult? {
        if (fid <= 0L || portrait.isBlank()) return null
        val cardJson = postTiebacSigned(
            "/c/f/forum/getUserForumLevelInfo",
            listOf(
                "forum_id" to fid.toString(),
                "friend_portrait" to portrait
            )
        ) ?: return null

        val data = cardJson.optJSONObject("data") ?: return null
        val ufo = data.optJSONObject("user_forum_info")
        val ui = data.optJSONObject("user_info")
        val uid = ui?.optLong("id", 0L) ?: 0L

        val isFollow = if (ufo != null && ufo.has("is_follow") && !ufo.isNull("is_follow")) {
            ufo.optInt("is_follow", -1).let { if (it == 1) true else if (it == 0) false else null }
        } else null
        val followDays = if (ufo != null && ufo.has("follow_days") && !ufo.isNull("follow_days")) {
            ufo.optInt("follow_days")
        } else null
        val signDays = if (ufo != null && ufo.has("sign_days") && !ufo.isNull("sign_days")) {
            ufo.optInt("sign_days")
        } else null
        val level = if (ufo != null && ufo.has("level_id") && !ufo.isNull("level_id")) {
            ufo.optInt("level_id")
        } else null

        val relationValid = ufo != null && (isFollow != null || followDays != null || level != null)
        return CardResult(
            uid = uid,
            isFollow = isFollow,
            followDays = followDays,
            signDays = signDays,
            level = level,
            relationValid = relationValid
        )
    }

    private fun fetchClientLikeBars(uid: Long): Pair<Boolean, List<FollowedBarEntry>> {
        if (uid <= 0L) return false to emptyList()
        val entries = mutableListOf<FollowedBarEntry>()
        var anySuccess = false
        for (pageNo in 1..3) {
            val likeJson = postTiebacSigned(
                "/c/f/forum/like",
                listOf(
                    "friend_uid" to uid.toString(),
                    "page_no" to pageNo.toString(),
                    "page_size" to "150"
                )
            ) ?: break
            anySuccess = true
            val fl = likeJson.optJSONObject("forum_list") ?: break
            for (arrKey in listOf("non-gconforum", "gconforum")) {
                val arr = fl.optJSONArray(arrKey) ?: continue
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val name = CsShieldRuleEngine.normalizeBarName(obj.optString("name"))
                    val lv = obj.optInt("level_id", 0)
                    if (name.isNotEmpty()) {
                        entries.add(FollowedBarEntry(name, lv))
                    }
                }
            }
            val hasMore = likeJson.optString("has_more") == "1" || likeJson.optInt("has_more", 0) == 1
            if (!hasMore) break
        }
        return anySuccess to entries
    }

    private val U_F_ITEM_REGEX = Regex(
        """<a\b([^>]*class\s*=\s*["'][^"']*u-f-item[^"']*["'][^>]*)>(.*?)</a>""",
        setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
    )
    private val HREF_KW_REGEX = Regex("""[?&]kw=([^&"'\s>]+)""", RegexOption.IGNORE_CASE)
    private val TITLE_ATTR_REGEX = Regex("""title\s*=\s*(?:"([^"]*)"|'([^']*)')""", RegexOption.IGNORE_CASE)
    private val LV_REGEX = Regex("""lv(\d+)""", RegexOption.IGNORE_CASE)
    private val N_NAME_REGEX = Regex(
        """<a\b([^>]*class\s*=\s*["'][^"']*\bn_name\b[^"']*["'][^>]*)>(.*?)</a>""",
        setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
    )
    private val FEED_CONTAINER_REGEX = Regex(
        """<(div|li)\b[^>]*class\s*=\s*["'][^"']*(?:n_contain|ihome_hot_feed)[^"']*["'][^>]*>(.*?)</\1>""",
        setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
    )
    private val FEED_LINK_KW_REGEX = Regex(
        """<a\b[^>]*href\s*=\s*(?:"([^"]*[?&]kw=[^"]*)"|'([^']*[?&]kw=[^']*)')[^>]*>(.*?)</a>""",
        setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
    )
    private val TAG_STRIP_REGEX = Regex("""<[^>]+>""")
    private val NUMERIC_ENTITY_REGEX = Regex("""&#(x?[0-9a-fA-F]+);""")

    private fun unescapeHtmlEntities(raw: String): String {
        if (!raw.contains('&')) return raw
        val basic = raw
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
            .replace("&nbsp;", " ")
        return NUMERIC_ENTITY_REGEX.replace(basic) { mr ->
            val codeStr = mr.groupValues[1]
            val code = if (codeStr.startsWith("x", ignoreCase = true)) {
                codeStr.substring(1).toIntOrNull(16)
            } else {
                codeStr.toIntOrNull(10)
            }
            if (code != null && code in 1..0x10FFFF) {
                String(Character.toChars(code))
            } else {
                mr.value
            }
        }
    }

    private fun decodeUrlSafe(s: String): String {
        val unescaped = unescapeHtmlEntities(s)
        val utf8 = runCatching { URLDecoder.decode(unescaped, "UTF-8") }.getOrDefault(unescaped)
        return if (utf8.contains('\uFFFD')) {
            runCatching { URLDecoder.decode(unescaped, "GB18030") }.getOrDefault(utf8)
        } else {
            utf8
        }
    }

    private fun mergeBar(barMap: MutableMap<String, Int>, rawName: String?, level: Int) {
        val bn = CsShieldRuleEngine.normalizeBarName(unescapeHtmlEntities(rawName ?: ""))
        if (bn.isNotEmpty()) {
            barMap[bn] = maxOf(barMap[bn] ?: 0, level)
        }
    }

    suspend fun fetchInspectData(
        forumName: String,
        hintForumId: Long,
        portraitRaw: String,
        userNameRaw: String,
        fallbackUid: Long = 0L,
        needGlobal: Boolean = true,
        needRelation: Boolean = true
    ): ShieldInspectResult = withContext(Dispatchers.IO) {
        val normalizedBar = CsShieldRuleEngine.normalizeBarName(forumName)
        var cleanPid = CsShieldRuleEngine.cleanPortrait(portraitRaw)
        val userName = CsShieldRuleEngine.sanitizeUserName(userNameRaw)
        val fid = if (needRelation) resolveForumId(normalizedBar, hintForumId) else hintForumId

        var uid = fallbackUid
        var isFollowCurrentBar: Boolean? = null
        var followDays: Int? = null
        var signDays: Int? = null
        var barLevel: Int? = null
        var relationValid = false

        // 1. 分吧关系接口 getUserForumLevelInfo（即使全局缓存已命中，跨吧也只需单发这一路）
        if (needRelation && cleanPid.isNotEmpty() && fid > 0L) {
            queryInBarRelation(fid, cleanPid)?.let { card ->
                if (card.uid > 0L) uid = card.uid
                isFollowCurrentBar = card.isFollow
                followDays = card.followDays
                signDays = card.signDays
                barLevel = card.level
                relationValid = card.relationValid
            }
        }

        val barMap = LinkedHashMap<String, Int>()
        val recentSet = LinkedHashSet<String>()
        var tbAgeYears: Double? = null
        var followedCount: Int? = null
        var profileHidden = false
        var globalValid = false
        var hasDirectLikeList = false

        // 2. 全局画像（三路：客户端 /c/f/forum/like + 网页名片 /home/get/panel + 主页 /home/main）
        if (needGlobal || (cleanPid.isEmpty() && needRelation)) {
            // 2a. 若已有 uid，先拉 /c/f/forum/like (最多3页=450吧)
            if (needGlobal && uid > 0L) {
                val (likeOk, likeBars) = fetchClientLikeBars(uid)
                if (likeOk) {
                    globalValid = true
                    if (likeBars.isNotEmpty()) hasDirectLikeList = true
                    for (fb in likeBars) {
                        mergeBar(barMap, fb.name, fb.level)
                    }
                }
            }

            // 2b. /home/get/panel
            val panelQuery = if (cleanPid.isNotEmpty()) {
                "id=${URLEncoder.encode(cleanPid, "UTF-8")}"
            } else if (userName.isNotEmpty()) {
                "un=${URLEncoder.encode(userName, "UTF-8")}"
            } else ""

            val panelText = if (panelQuery.isNotEmpty()) {
                runCatching {
                    getWebText("https://tieba.baidu.com/home/get/panel?ie=utf-8&$panelQuery")
                }.onFailure {
                    if (it is ShieldRateLimitException) throw it
                }.getOrNull()
            } else null

            if (!panelText.isNullOrBlank()) {
                runCatching {
                    val panelJson = JSONObject(panelText)
                    val noCode = panelJson.optInt("no", panelJson.optInt("error_code", 0))
                    val data = if (noCode == 0) panelJson.optJSONObject("data") else null
                    if (data != null) {
                        globalValid = true
                        if (cleanPid.isEmpty()) {
                            val resolved = CsShieldRuleEngine.cleanPortrait(data.optString("portrait"))
                            if (resolved.isNotEmpty()) {
                                cleanPid = resolved
                                if (needRelation && fid > 0L && !relationValid) {
                                    queryInBarRelation(fid, resolved)?.let { card ->
                                        if (card.uid > 0L) uid = card.uid
                                        isFollowCurrentBar = card.isFollow
                                        followDays = card.followDays
                                        signDays = card.signDays
                                        barLevel = card.level
                                        relationValid = card.relationValid
                                    }
                                }
                            }
                        }
                        if (uid <= 0L) {
                            uid = data.optLong("id", 0L)
                            if (needGlobal && uid > 0L && barMap.isEmpty()) {
                                val (likeOk, likeBars) = fetchClientLikeBars(uid)
                                if (likeOk && likeBars.isNotEmpty()) {
                                    hasDirectLikeList = true
                                    for (fb in likeBars) {
                                        mergeBar(barMap, fb.name, fb.level)
                                    }
                                }
                            }
                        }
                        val tbAgeStr = data.optString("tb_age", "")
                        if (tbAgeStr.isNotEmpty() && tbAgeStr != "-") {
                            tbAgeYears = tbAgeStr.toDoubleOrNull()
                        }
                        if (data.has("followed_count") && !data.isNull("followed_count")) {
                            followedCount = data.optInt("followed_count")
                        }
                        val likeArr = data.optJSONArray("like_forum")
                        if (likeArr != null) {
                            if (likeArr.length() > 0) hasDirectLikeList = true
                            for (i in 0 until likeArr.length()) {
                                val obj = likeArr.optJSONObject(i) ?: continue
                                mergeBar(barMap, obj.optString("forum_name"), obj.optInt("level_id", 0))
                            }
                        }
                        val honor = data.optJSONObject("honor")
                        val grade = honor?.optJSONObject("grade")
                        if (grade != null) {
                            val keys = grade.keys()
                            while (keys.hasNext()) {
                                val k = keys.next()
                                val gObj = grade.optJSONObject(k) ?: continue
                                val lv = gObj.optInt("level", 0)
                                val flist = gObj.optJSONArray("forum_list") ?: continue
                                for (i in 0 until flist.length()) {
                                    mergeBar(barMap, flist.optString(i), lv)
                                }
                            }
                        }
                    }
                }
            }

            // 2c. /home/main 补齐公开关注 + 限定动态容器内最近活跃吧 + 锁主页状态
            if (needGlobal && (cleanPid.isNotEmpty() || userName.isNotEmpty())) {
                val mainQuery = if (cleanPid.isNotEmpty()) {
                    "id=${URLEncoder.encode(cleanPid, "UTF-8")}&fr=pb"
                } else {
                    "un=${URLEncoder.encode(userName, "UTF-8")}&fr=pb"
                }
                val mainHtml = runCatching {
                    getWebText("https://tieba.baidu.com/home/main?$mainQuery")
                }.onFailure {
                    if (it is ShieldRateLimitException) throw it
                }.getOrNull()

                if (!mainHtml.isNullOrBlank()) {
                    globalValid = true
                    var fItemCount = 0
                    for (m in U_F_ITEM_REGEX.findAll(mainHtml)) {
                        fItemCount++
                        val attrs = m.groupValues[1]
                        val inner = m.groupValues[2]
                        val kwName = HREF_KW_REGEX.find(attrs)?.groupValues?.getOrNull(1)?.let { decodeUrlSafe(it) }
                        val titleRaw = TITLE_ATTR_REGEX.find(attrs)?.let {
                            it.groupValues[1].ifEmpty { it.groupValues[2] }
                        }
                        val innerText = TAG_STRIP_REGEX.replace(inner, "").trim()
                        val lv = LV_REGEX.find("$attrs $inner")?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
                        val barNamePicked = when {
                            !titleRaw.isNullOrBlank() -> titleRaw
                            !kwName.isNullOrBlank() -> kwName
                            else -> innerText
                        }
                        mergeBar(barMap, barNamePicked, lv)
                    }

                    for (nm in N_NAME_REGEX.findAll(mainHtml)) {
                        val attrs = nm.groupValues[1]
                        val innerText = unescapeHtmlEntities(TAG_STRIP_REGEX.replace(nm.groupValues[2], "")).trim()
                        val titleAttr = TITLE_ATTR_REGEX.find(attrs)?.let {
                            unescapeHtmlEntities(it.groupValues[1].ifEmpty { it.groupValues[2] })
                        }
                        val kwAttr = HREF_KW_REGEX.find(attrs)?.groupValues?.getOrNull(1)?.let { decodeUrlSafe(it) }
                        val candidate = listOfNotNull(titleAttr, kwAttr, innerText)
                            .firstOrNull { it.isNotBlank() }
                        val bn = CsShieldRuleEngine.normalizeBarName(candidate)
                        if (bn.isNotEmpty()) recentSet.add(bn)
                    }

                    for (blockMatch in FEED_CONTAINER_REGEX.findAll(mainHtml)) {
                        val blockHtml = blockMatch.groupValues[2]
                        for (lm in FEED_LINK_KW_REGEX.findAll(blockHtml)) {
                            val href = lm.groupValues[1].ifEmpty { lm.groupValues[2] }
                            val kwParam = HREF_KW_REGEX.find(href)?.groupValues?.getOrNull(1)
                            val kw = kwParam?.let { CsShieldRuleEngine.normalizeBarName(decodeUrlSafe(it)) }.orEmpty()
                            if (kw.isNotEmpty()) recentSet.add(kw)
                        }
                    }

                    val explicitHide = mainHtml.contains("隐藏了个人动态") ||
                        mainHtml.contains("该用户已设置隐藏") ||
                        mainHtml.contains("隐藏关注的吧") ||
                        mainHtml.contains("隐藏了个人主页")
                    val implicitHide = !hasDirectLikeList && fItemCount == 0 && (followedCount ?: 0) > barMap.size
                    profileHidden = explicitHide || implicitHide
                }
            }
        }

        val now = System.currentTimeMillis()
        val canonicalUserKey = when {
            cleanPid.isNotEmpty() -> cleanPid
            uid > 0L -> "uid:$uid"
            userName.isNotEmpty() -> "un:$userName"
            else -> ""
        }

        val globalProfile = if (needGlobal && globalValid && canonicalUserKey.isNotEmpty()) {
            UserGlobalProfile(
                userKey = canonicalUserKey,
                uid = uid,
                portrait = cleanPid,
                userName = userName,
                tbAgeYears = tbAgeYears,
                followedCount = followedCount,
                followedBars = barMap.entries.map { FollowedBarEntry(it.key, it.value) },
                recentPostBars = recentSet.toList(),
                profileHidden = profileHidden,
                fetchedAt = now
            )
        } else null

        val forumRelation = if (needRelation && relationValid && canonicalUserKey.isNotEmpty() && normalizedBar.isNotEmpty()) {
            UserForumRelation(
                relationKey = "$normalizedBar::$canonicalUserKey",
                forumName = normalizedBar,
                userKey = canonicalUserKey,
                forumId = fid,
                uid = uid,
                portrait = cleanPid,
                isFollow = isFollowCurrentBar,
                followDays = followDays,
                signDays = signDays,
                barLevel = barLevel,
                fetchedAt = now
            )
        } else null

        ShieldInspectResult(
            canonicalUserKey = canonicalUserKey,
            resolvedPortrait = cleanPid,
            resolvedUid = uid,
            globalProfile = globalProfile,
            forumRelation = forumRelation
        )
    }
}
