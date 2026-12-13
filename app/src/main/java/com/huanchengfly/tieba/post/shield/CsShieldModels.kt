package com.huanchengfly.tieba.post.shield

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable
import java.util.Locale

val PRESET_BANNED_POOL: List<String> = listOf(
    "抗压背锅",
    "donk",
    "zywoo",
    "niko",
    "monesy",
    "s1mple",
    "孙笑川",
    "宫漫"
)

val FOLLOW_DAYS_PRESETS: List<Pair<String, Int>> = listOf(
    "关闭(0天)" to 0,
    "30天" to 30,
    "90天" to 90,
    "180天" to 180,
    "200天" to 200,
    "365天" to 365
)

@Immutable
@Serializable
data class ForumRuleProfile(
    val useCustomRules: Boolean = false,
    val bannedBarsMode: String = "extend", // "extend" | "replace"
    val bannedBars: List<String> = emptyList(),
    val minLevel: Int = 7,
    val minFollowDays: Int = 200,
    val blockUnfollowed: Boolean = true,
    val hiddenProfilePolicy: String = "warn", // "warn" | "block" | "allow"
    val displayMode: String = "fold", // "fold" | "hide"
    val showCleanBadge: Boolean = true,
    val whitelist: List<String> = emptyList()
)

@Immutable
@Serializable
data class CsShieldConfig(
    val schemaVersion: Int = 3,
    val enabled: Boolean = true,
    val targetBars: List<String> = listOf("cs赛事"),
    val bannedPool: List<String> = PRESET_BANNED_POOL,
    val bannedBars: List<String> = listOf("抗压背锅"),
    val minLevel: Int = 7,
    val minFollowDays: Int = 200,
    val blockUnfollowed: Boolean = true,
    val hiddenProfilePolicy: String = "warn", // "warn" | "block" | "allow"
    val displayMode: String = "fold", // "fold" | "hide"
    val showCleanBadge: Boolean = true,
    val whitelist: List<String> = emptyList(),
    val forumProfiles: Map<String, ForumRuleProfile> = emptyMap()
)

@Immutable
@Serializable
data class FollowedBarEntry(
    val name: String,
    val level: Int = 0
)

@Immutable
data class UserGlobalProfile(
    val userKey: String,
    val uid: Long,
    val portrait: String,
    val userName: String,
    val tbAgeYears: Double?,
    val followedCount: Int?,
    val followedBars: List<FollowedBarEntry>,
    val recentPostBars: List<String>,
    val profileHidden: Boolean,
    val fetchedAt: Long
)

@Immutable
data class UserForumRelation(
    val relationKey: String,
    val forumName: String,
    val userKey: String,
    val forumId: Long,
    val uid: Long,
    val portrait: String,
    val isFollow: Boolean?,
    val followDays: Int?,
    val signDays: Int?,
    val barLevel: Int?,
    val fetchedAt: Long
)

@Immutable
data class CsShieldDecision(
    val blocked: Boolean,
    val reasons: List<String> = emptyList(),
    val warnText: String = "",
    val cleanBadgeText: String = "",
    val isInspecting: Boolean = false
)

@Immutable
data class CompiledWhitelist(
    val portraits: Set<String> = emptySet(),
    val uids: Set<Long> = emptySet(),
    val names: Set<String> = emptySet()
) {
    fun matches(cleanPid: String, cleanName: String, uid: Long): Boolean {
        if (cleanPid.isNotEmpty() && portraits.contains(cleanPid)) return true
        if (uid > 0L && uids.contains(uid)) return true
        if (cleanName.isNotEmpty() && names.contains(cleanName)) return true
        return false
    }
}

@Immutable
data class CompiledForumRule(
    val forumName: String,
    val bannedSet: Set<String>,
    val minLevel: Int,
    val minFollowDays: Int,
    val blockUnfollowed: Boolean,
    val hiddenProfilePolicy: String,
    val displayMode: String,
    val showCleanBadge: Boolean,
    val whitelist: CompiledWhitelist
)

@Immutable
data class CompiledShieldState(
    val config: CsShieldConfig,
    val rulesByForum: Map<String, CompiledForumRule>,
    val globalWhitelist: CompiledWhitelist
) {
    fun ruleFor(forumName: String?): CompiledForumRule? {
        if (!config.enabled) return null
        val nb = CsShieldRuleEngine.normalizeBarName(forumName)
        if (nb.isEmpty()) return null
        return rulesByForum[nb]
    }
}

object CsShieldRuleEngine {
    private val PORTRAIT_REGEX = Regex("(tb\\.1\\.[a-zA-Z0-9._-]+)")
    private val HEX_PORTRAIT_REGEX = Regex("^[0-9a-fA-F]{16,64}$")
    private val IMG_EXT_REGEX = Regex("\\.(jpg|jpeg|png|webp|gif)$", RegexOption.IGNORE_CASE)
    private val INTRINSIC_BA_WORDS = setOf(
        "网吧", "贴吧", "酒吧", "唱吧", "书吧", "水吧", "茶吧", "氧吧", "迪吧", "餐吧", "吧"
    )
    private val INVALID_USER_TOKENS = setOf(
        "", "0", "该用户", "未知用户", "匿名用户", "null"
    )

    fun normalizeBarName(raw: String?): String {
        val s = (raw ?: "").trim().lowercase(Locale.ROOT)
        if (s.isEmpty()) return ""
        if (s in INTRINSIC_BA_WORDS) return s
        return if (s.endsWith("吧") && s.length > 1) {
            s.removeSuffix("吧").trim()
        } else {
            s
        }
    }

    private fun stripImageExt(value: String): String {
        return value.replace(IMG_EXT_REGEX, "").trimEnd('.').trim()
    }

    fun cleanPortrait(raw: String?): String {
        val str = (raw ?: "")
            .trim()
            .substringBefore("?")
            .substringBefore("&")
            .substringBefore("#")
            .trim()
        if (str.isEmpty()) return ""
        val m = PORTRAIT_REGEX.find(str)
        if (m != null) {
            return stripImageExt(m.groupValues[1])
        }
        val tail = stripImageExt(str.substringAfterLast('/'))
        if (HEX_PORTRAIT_REGEX.matches(tail)) {
            return tail.lowercase(Locale.ROOT)
        }
        return ""
    }

    fun sanitizeUserName(raw: String?): String {
        val trimmed = (raw ?: "").trim()
        return if (trimmed.lowercase(Locale.ROOT) in INVALID_USER_TOKENS) "" else trimmed
    }

    fun buildWhitelistEntry(portrait: String?, userName: String?, uid: Long = 0L): String {
        val pid = cleanPortrait(portrait)
        val cleanName = sanitizeUserName(userName)
        return when {
            pid.isNotEmpty() -> if (cleanName.isNotEmpty()) "$pid#$cleanName" else pid
            uid > 0L -> if (cleanName.isNotEmpty()) "uid:$uid#$cleanName" else "uid:$uid"
            cleanName.isNotEmpty() -> cleanName
            else -> ""
        }
    }

    fun sanitizeWhitelistToken(raw: String?): String {
        val trimmed = (raw ?: "").trim()
        if (trimmed.isEmpty()) return ""
        val hashIdx = trimmed.indexOf('#')
        val coreRaw = if (hashIdx >= 0) trimmed.substring(0, hashIdx).trim() else trimmed
        val noteRaw = if (hashIdx >= 0) sanitizeUserName(trimmed.substring(hashIdx + 1)) else ""
        if (coreRaw.lowercase(Locale.ROOT) in INVALID_USER_TOKENS) return ""
        val pid = cleanPortrait(coreRaw)
        val normalizedCore = when {
            pid.isNotEmpty() -> pid
            coreRaw.startsWith("uid:", ignoreCase = true) -> {
                val parsedUid = coreRaw.substring(4).trim().toLongOrNull() ?: 0L
                if (parsedUid > 0L) "uid:$parsedUid" else return ""
            }
            coreRaw.all { it.isDigit() } -> {
                val parsedUid = coreRaw.toLongOrNull() ?: 0L
                if (parsedUid > 0L) "uid:$parsedUid" else return ""
            }
            else -> sanitizeUserName(coreRaw).ifEmpty { return "" }
        }
        return if (noteRaw.isNotEmpty()) "$normalizedCore#$noteRaw" else normalizedCore
    }

    fun whitelistEntryMatches(
        rawEntry: String,
        cleanPid: String,
        cleanName: String,
        uid: Long
    ): Boolean {
        val core = rawEntry.substringBefore('#').trim()
        if (core.isEmpty() || core.lowercase(Locale.ROOT) in INVALID_USER_TOKENS) return false
        val entryPid = cleanPortrait(core)
        if (entryPid.isNotEmpty()) {
            return cleanPid.isNotEmpty() && cleanPid == entryPid
        }
        if (core.startsWith("uid:", ignoreCase = true)) {
            val entryUid = core.substring(4).trim().toLongOrNull() ?: 0L
            return entryUid > 0L && uid == entryUid
        }
        if (core.all { it.isDigit() }) {
            val entryUid = core.toLongOrNull() ?: 0L
            return entryUid > 0L && uid == entryUid
        }
        return cleanName.isNotEmpty() && cleanName == core
    }

    fun formatWhitelistChipLabel(rawEntry: String): String {
        val hashIdx = rawEntry.indexOf('#')
        if (hashIdx <= 0) {
            return if (rawEntry.startsWith("tb.1.") && rawEntry.length > 18) {
                "${rawEntry.take(15)}…"
            } else {
                rawEntry
            }
        }
        val idPart = rawEntry.substring(0, hashIdx)
        val notePart = rawEntry.substring(hashIdx + 1)
        val shortId = when {
            idPart.startsWith("uid:") -> idPart
            idPart.length > 12 -> "${idPart.take(10)}…"
            else -> idPart
        }
        return if (notePart.isNotEmpty()) "$notePart ($shortId)" else shortId
    }

    fun compileWhitelist(entries: List<String>): CompiledWhitelist {
        val portraits = HashSet<String>()
        val uids = HashSet<Long>()
        val names = HashSet<String>()
        for (raw in entries) {
            val core = raw.substringBefore('#').trim()
            if (core.isEmpty() || core.lowercase(Locale.ROOT) in INVALID_USER_TOKENS) continue
            val pid = cleanPortrait(core)
            when {
                pid.isNotEmpty() -> portraits.add(pid)
                core.startsWith("uid:", ignoreCase = true) -> {
                    core.substring(4).trim().toLongOrNull()?.takeIf { it > 0L }?.let { uids.add(it) }
                }
                core.all { it.isDigit() } -> {
                    core.toLongOrNull()?.takeIf { it > 0L }?.let { uids.add(it) }
                }
                else -> names.add(core)
            }
        }
        return CompiledWhitelist(
            portraits = portraits,
            uids = uids,
            names = names
        )
    }

    fun uniqueNormalizedList(items: List<String>): List<String> {
        val out = mutableListOf<String>()
        val seen = HashSet<String>()
        for (item in items) {
            val n = normalizeBarName(item)
            if (n.isNotEmpty() && seen.add(n)) {
                out.add(n)
            }
        }
        return out
    }

    private fun sanitizePolicy(policy: String): String = when (policy) {
        "warn", "block", "allow" -> policy
        else -> "warn"
    }

    private fun sanitizeDisplayMode(mode: String): String = when (mode) {
        "fold", "hide" -> mode
        else -> "fold"
    }

    fun sanitizeWhitelist(items: List<String>): List<String> {
        val out = mutableListOf<String>()
        val seenCores = HashSet<String>()
        for (item in items) {
            val sanitized = sanitizeWhitelistToken(item)
            if (sanitized.isNotEmpty()) {
                val core = sanitized.substringBefore('#')
                if (seenCores.add(core)) {
                    out.add(sanitized)
                }
            }
        }
        return out
    }

    fun cloneFromGlobal(cfg: CsShieldConfig, useCustomRules: Boolean = true): ForumRuleProfile {
        val days = cfg.minFollowDays.coerceIn(0, 9999)
        return ForumRuleProfile(
            useCustomRules = useCustomRules,
            bannedBarsMode = "extend",
            bannedBars = emptyList(),
            minLevel = cfg.minLevel.coerceIn(0, 18),
            minFollowDays = days,
            blockUnfollowed = if (days > 0) true else cfg.blockUnfollowed,
            hiddenProfilePolicy = sanitizePolicy(cfg.hiddenProfilePolicy),
            displayMode = sanitizeDisplayMode(cfg.displayMode),
            showCleanBadge = cfg.showCleanBadge,
            whitelist = emptyList()
        )
    }

    fun sanitizeConfig(raw: CsShieldConfig): CsShieldConfig {
        val targets = uniqueNormalizedList(raw.targetBars).ifEmpty { listOf("cs赛事") }
        val activeBanned = uniqueNormalizedList(raw.bannedBars)
        val days = raw.minFollowDays.coerceIn(0, 9999)
        val extraFromProfiles = raw.forumProfiles.values.flatMap { it.bannedBars }
        val pool = uniqueNormalizedList(raw.bannedPool + activeBanned + extraFromProfiles)
        val wl = sanitizeWhitelist(raw.whitelist)

        val cleanedProfiles = LinkedHashMap<String, ForumRuleProfile>()
        for ((k, prof) in raw.forumProfiles) {
            val nb = normalizeBarName(k)
            if (nb.isEmpty()) continue
            val profDays = prof.minFollowDays.coerceIn(0, 9999)
            cleanedProfiles[nb] = ForumRuleProfile(
                useCustomRules = prof.useCustomRules,
                bannedBarsMode = if (prof.bannedBarsMode == "replace") "replace" else "extend",
                bannedBars = uniqueNormalizedList(prof.bannedBars),
                minLevel = prof.minLevel.coerceIn(0, 18),
                minFollowDays = profDays,
                blockUnfollowed = if (profDays > 0) true else prof.blockUnfollowed,
                hiddenProfilePolicy = sanitizePolicy(prof.hiddenProfilePolicy),
                displayMode = sanitizeDisplayMode(prof.displayMode),
                showCleanBadge = prof.showCleanBadge,
                whitelist = sanitizeWhitelist(prof.whitelist)
            )
        }

        return CsShieldConfig(
            schemaVersion = 3,
            enabled = raw.enabled,
            targetBars = targets,
            bannedPool = pool,
            bannedBars = activeBanned,
            minLevel = raw.minLevel.coerceIn(0, 18),
            minFollowDays = days,
            blockUnfollowed = if (days > 0) true else raw.blockUnfollowed,
            hiddenProfilePolicy = sanitizePolicy(raw.hiddenProfilePolicy),
            displayMode = sanitizeDisplayMode(raw.displayMode),
            showCleanBadge = raw.showCleanBadge,
            whitelist = wl,
            forumProfiles = cleanedProfiles
        )
    }

    fun compileState(rawConfig: CsShieldConfig): CompiledShieldState {
        val cfg = sanitizeConfig(rawConfig)
        val globalWl = compileWhitelist(cfg.whitelist)
        val globalBanned = cfg.bannedBars.map { normalizeBarName(it) }.filter { it.isNotEmpty() }

        val map = LinkedHashMap<String, CompiledForumRule>(cfg.targetBars.size)
        for (targetBar in cfg.targetBars) {
            val nb = normalizeBarName(targetBar)
            if (nb.isEmpty()) continue
            val prof = cfg.forumProfiles[nb]?.takeIf { it.useCustomRules }
            val combinedBanned = if (prof == null) {
                globalBanned
            } else if (prof.bannedBarsMode == "replace") {
                prof.bannedBars
            } else {
                globalBanned + prof.bannedBars
            }
            // 本吧自封豁免：屏蔽名单自动排除当前所在贴吧
            val bannedSet = combinedBanned
                .map { normalizeBarName(it) }
                .filter { it.isNotEmpty() && it != nb }
                .toHashSet()

            val effectiveMinDays = prof?.minFollowDays ?: cfg.minFollowDays
            val effectiveBlockUnfollowed = if (effectiveMinDays > 0) {
                true
            } else {
                prof?.blockUnfollowed ?: cfg.blockUnfollowed
            }
            val combinedWl = if (prof == null || prof.whitelist.isEmpty()) {
                globalWl
            } else {
                compileWhitelist(cfg.whitelist + prof.whitelist)
            }

            map[nb] = CompiledForumRule(
                forumName = nb,
                bannedSet = bannedSet,
                minLevel = prof?.minLevel ?: cfg.minLevel,
                minFollowDays = effectiveMinDays,
                blockUnfollowed = effectiveBlockUnfollowed,
                hiddenProfilePolicy = prof?.hiddenProfilePolicy ?: cfg.hiddenProfilePolicy,
                displayMode = prof?.displayMode ?: cfg.displayMode,
                showCleanBadge = prof?.showCleanBadge ?: cfg.showCleanBadge,
                whitelist = combinedWl
            )
        }
        return CompiledShieldState(
            config = cfg,
            rulesByForum = map,
            globalWhitelist = globalWl
        )
    }

    fun evaluate(
        rule: CompiledForumRule,
        portrait: String,
        userName: String,
        uid: Long,
        localLevel: Int?,
        globalProfile: UserGlobalProfile?,
        relation: UserForumRelation?
    ): CsShieldDecision {
        val cleanPid = cleanPortrait(portrait)
        val cleanName = sanitizeUserName(userName)
        if (rule.whitelist.matches(cleanPid, cleanName, uid)) {
            return CsShieldDecision(blocked = false)
        }

        val reasons = mutableListOf<String>()

        // 1. 本吧等级判定 (minLevel == 0 代表关闭；relation.barLevel 允许真实 0 级触发拦截)
        val effectiveLevel: Int? = relation?.barLevel?.takeIf { it >= 0 }
            ?: localLevel?.takeIf { it > 0 }
            ?: globalProfile?.followedBars
                ?.firstOrNull { normalizeBarName(it.name) == rule.forumName }
                ?.level
                ?.takeIf { it >= 0 }

        if (rule.minLevel > 0 && effectiveLevel != null && effectiveLevel < rule.minLevel) {
            reasons.add("本吧${effectiveLevel}级(<${rule.minLevel}级)")
        }

        // 2. 未关注本吧(0天)路人 & 关注本吧最低天数判定 (minFollowDays > 0 时强制拦截未关注)
        if (relation != null) {
            if (relation.isFollow == false) {
                if (rule.blockUnfollowed || rule.minFollowDays > 0) {
                    reasons.add("未关注本吧(0天)")
                }
            } else if (
                rule.minFollowDays > 0 &&
                relation.followDays != null &&
                relation.followDays < rule.minFollowDays
            ) {
                reasons.add("关注本吧仅${relation.followDays}天(<${rule.minFollowDays}天)")
            }
        }

        // 3. 黑名单成分贴吧（归一化精确匹配，已剔除本吧自封）
        if (globalProfile != null && rule.bannedSet.isNotEmpty()) {
            val hitFollow = globalProfile.followedBars
                .map { FollowedBarEntry(normalizeBarName(it.name), it.level) }
                .filter { rule.bannedSet.contains(it.name) }
                .map { if (it.level > 0) "${it.name}吧(${it.level}级)" else "${it.name}吧" }
            val hitRecent = globalProfile.recentPostBars
                .map { normalizeBarName(it) }
                .filter { rule.bannedSet.contains(it) }
                .map { "${it}吧" }
            val allHits = (hitFollow + hitRecent).distinct()
            if (allHits.isNotEmpty()) {
                val tag = if (hitFollow.isNotEmpty()) "成分命中" else "近期活跃"
                reasons.add("$tag[${allHits.joinToString("/")}]")
            }
        }

        // 4. 锁主页隐藏成分策略
        if (globalProfile?.profileHidden == true && reasons.isEmpty()) {
            when (rule.hiddenProfilePolicy) {
                "block" -> reasons.add("锁主页隐藏关注列表")
                "warn" -> return CsShieldDecision(
                    blocked = false,
                    warnText = "⚠️隐藏成分",
                    isInspecting = relation == null
                )
            }
        }

        // 5. 正常绿标：仅对已关注本吧且拿到了 followDays 的吧友展示
        val cleanBadge = if (
            reasons.isEmpty() &&
            rule.showCleanBadge &&
            relation?.isFollow == true &&
            relation.followDays != null
        ) {
            "关注${relation.followDays}天"
        } else {
            ""
        }

        return CsShieldDecision(
            blocked = reasons.isNotEmpty(),
            reasons = reasons,
            cleanBadgeText = cleanBadge,
            isInspecting = (globalProfile == null || relation == null) && reasons.isEmpty()
        )
    }
}
