package com.huanchengfly.tieba.post.shield

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.min

object CsShieldManager {
    private const val PREF_NAME = "cs_tieba_shield_prefs"
    private const val KEY_CONFIG_JSON = "cs_shield_config_v31"
    private const val LEGACY_KEY_CONFIG_JSON = "cs_shield_config_v21"
    private const val CACHE_TTL_MS = 24L * 3600L * 1000L
    private const val MAX_GLOBAL_CACHE = 2000
    private const val MAX_RELATION_CACHE = 4000
    private const val MAX_ALIAS_CACHE = 4000

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
    }

    private class BoundedLruCache<K, V>(private val maxCapacity: Int) {
        private val map = object : LinkedHashMap<K, V>(64, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>?): Boolean {
                return size > maxCapacity
            }
        }

        @Synchronized
        operator fun get(key: K): V? = map[key]

        @Synchronized
        operator fun set(key: K, value: V) {
            map[key] = value
        }

        @Synchronized
        fun remove(key: K): V? = map.remove(key)

        @Synchronized
        fun clear() {
            map.clear()
        }

        @Synchronized
        fun size(): Int = map.size
    }

    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var inspectRootJob: Job = SupervisorJob()
    private val inspectSemaphore = Semaphore(permits = 2)
    private val inFlightKeys = ConcurrentHashMap.newKeySet<String>()

    private val globalCache = BoundedLruCache<String, UserGlobalProfile>(MAX_GLOBAL_CACHE)
    private val relationCache = BoundedLruCache<String, UserForumRelation>(MAX_RELATION_CACHE)
    private val aliasMap = BoundedLruCache<String, String>(MAX_ALIAS_CACHE)

    private val cacheGeneration = AtomicInteger(0)
    private val consecutiveRateLimits = AtomicInteger(0)
    @Volatile
    private var backoffUntilMs: Long = 0L

    @Volatile
    private var prefs: SharedPreferences? = null

    @Volatile
    private var database: CsShieldDatabase? = null

    @Volatile
    private var pendingDiskSaveJob: Job? = null

    private val initialCompiled = CsShieldRuleEngine.compileState(CsShieldConfig())
    private val _configFlow = MutableStateFlow(initialCompiled.config)
    val configFlow: StateFlow<CsShieldConfig> = _configFlow.asStateFlow()

    private val _compiledFlow = MutableStateFlow(initialCompiled)
    val compiledFlow: StateFlow<CompiledShieldState> = _compiledFlow.asStateFlow()

    private val _cachedCountFlow = MutableStateFlow(0)
    val cachedCountFlow: StateFlow<Int> = _cachedCountFlow.asStateFlow()

    private val _cacheGenFlow = MutableStateFlow(0)
    val cacheGenFlow: StateFlow<Int> = _cacheGenFlow.asStateFlow()

    private val _userUpdateFlow = MutableSharedFlow<String>(
        replay = 0,
        extraBufferCapacity = 256,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )

    fun init(context: Context) {
        val appCtx = context.applicationContext
        if (prefs == null) {
            val sp = appCtx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            prefs = sp
            val savedJson = sp.getString(KEY_CONFIG_JSON, null)
                ?: sp.getString(LEGACY_KEY_CONFIG_JSON, null)
            if (!savedJson.isNullOrBlank()) {
                runCatching {
                    val decoded = json.decodeFromString<CsShieldConfig>(savedJson)
                    val compiled = CsShieldRuleEngine.compileState(decoded)
                    _configFlow.value = compiled.config
                    _compiledFlow.value = compiled
                }
            }
        }
        if (database == null) {
            database = CsShieldDatabase.getInstance(appCtx)
            ioScope.launch {
                val minTs = System.currentTimeMillis() - CACHE_TTL_MS
                runCatching {
                    val dao = database?.cacheDao() ?: return@launch
                    dao.deleteExpiredGlobal(minTs)
                    dao.deleteExpiredRelations(minTs)
                    val globals = dao.getValidGlobalProfiles(minTs)
                    for (e in globals) {
                        globalCache[e.userKey] = e.toDomain()
                    }
                    val rels = dao.getValidRelations(minTs)
                    for (e in rels) {
                        relationCache[e.relationKey] = e.toDomain()
                    }
                    _cachedCountFlow.value = globalCache.size()
                    _userUpdateFlow.tryEmit("*")
                }
            }
        }
    }

    fun isTargetForum(
        forumName: String?,
        compiled: CompiledShieldState = _compiledFlow.value
    ): Boolean {
        return compiled.ruleFor(forumName) != null
    }

    fun isTargetForum(forumName: String?, cfg: CsShieldConfig): Boolean {
        if (!cfg.enabled) return false
        val nb = CsShieldRuleEngine.normalizeBarName(forumName)
        if (nb.isEmpty()) return false
        return cfg.targetBars.any { CsShieldRuleEngine.normalizeBarName(it) == nb }
    }

    fun buildUserKey(portrait: String?, userName: String?, uid: Long = 0L): String {
        val pid = CsShieldRuleEngine.cleanPortrait(portrait)
        if (pid.isNotEmpty()) return pid
        if (uid > 0L) {
            val rawUidKey = "uid:$uid"
            return aliasMap[rawUidKey] ?: rawUidKey
        }
        val cleanName = CsShieldRuleEngine.sanitizeUserName(userName)
        if (cleanName.isNotEmpty()) {
            val rawNameKey = "un:$cleanName"
            return aliasMap[rawNameKey] ?: rawNameKey
        }
        return ""
    }

    fun buildRelationKey(forumName: String, userKey: String): String {
        val nb = CsShieldRuleEngine.normalizeBarName(forumName)
        return if (nb.isEmpty() || userKey.isEmpty()) "" else "$nb::$userKey"
    }

    fun observeUserStamp(userKey: String, relationKey: String): Flow<Long> {
        return _userUpdateFlow
            .filter { emitted ->
                emitted == "*" ||
                    (userKey.isNotEmpty() && emitted == userKey) ||
                    (relationKey.isNotEmpty() && emitted == relationKey)
            }
            .map { System.nanoTime() }
    }

    fun getCachedGlobal(userKey: String): UserGlobalProfile? {
        if (userKey.isEmpty()) return null
        val canonical = aliasMap[userKey] ?: userKey
        val p = globalCache[canonical] ?: globalCache[userKey] ?: return null
        if (System.currentTimeMillis() - p.fetchedAt >= CACHE_TTL_MS) {
            globalCache.remove(canonical)
            return null
        }
        return p
    }

    fun getCachedRelation(forumName: String, userKey: String): UserForumRelation? {
        val nb = CsShieldRuleEngine.normalizeBarName(forumName)
        if (nb.isEmpty() || userKey.isEmpty()) return null
        val canonical = aliasMap[userKey] ?: userKey
        val rKey = "$nb::$canonical"
        val rel = relationCache[rKey] ?: relationCache["$nb::$userKey"] ?: return null
        if (System.currentTimeMillis() - rel.fetchedAt >= CACHE_TTL_MS) {
            relationCache.remove(rKey)
            return null
        }
        return rel
    }

    fun evaluate(
        forumName: String,
        portrait: String?,
        userName: String?,
        uid: Long,
        localLevel: Int?,
        compiled: CompiledShieldState = _compiledFlow.value
    ): CsShieldDecision {
        val rule = compiled.ruleFor(forumName) ?: return CsShieldDecision(blocked = false)
        val cleanPid = CsShieldRuleEngine.cleanPortrait(portrait)
        val cleanName = CsShieldRuleEngine.sanitizeUserName(userName)
        val userKey = buildUserKey(cleanPid, cleanName, uid)
        val global = getCachedGlobal(userKey)
        val relation = getCachedRelation(rule.forumName, userKey)
        return CsShieldRuleEngine.evaluate(
            rule = rule,
            portrait = cleanPid.ifEmpty { global?.portrait ?: "" },
            userName = cleanName.ifEmpty { global?.userName ?: "" },
            uid = uid.takeIf { it > 0L } ?: global?.uid ?: relation?.uid ?: 0L,
            localLevel = localLevel,
            globalProfile = global,
            relation = relation
        )
    }

    suspend fun inspectIfNeeded(
        forumName: String,
        forumId: Long,
        portrait: String?,
        userName: String?,
        uid: Long = 0L
    ) {
        val rule = _compiledFlow.value.ruleFor(forumName) ?: return
        val cleanPid = CsShieldRuleEngine.cleanPortrait(portrait)
        val cleanName = CsShieldRuleEngine.sanitizeUserName(userName)
        val initialUserKey = buildUserKey(cleanPid, cleanName, uid)
        if (initialUserKey.isEmpty()) return

        // 白名单用户免发网抓请求
        if (rule.whitelist.matches(cleanPid, cleanName, uid)) return

        val needGlobalInit = getCachedGlobal(initialUserKey) == null
        val needRelInit = getCachedRelation(rule.forumName, initialUserKey) == null
        if (!needGlobalInit && !needRelInit) return

        // 全局风控指数退避等待（挂在调用方协程作用域，滑出屏幕自动取消）
        val waitMs = backoffUntilMs - System.currentTimeMillis()
        if (waitMs > 0L) {
            delay(waitMs)
        }

        val flightKey = "${rule.forumName}::$initialUserKey"
        if (!inFlightKeys.add(flightKey)) return

        try {
            inspectSemaphore.withPermit {
                val nowWait = backoffUntilMs - System.currentTimeMillis()
                if (nowWait > 0L) delay(nowWait)

                val needGlobal = getCachedGlobal(initialUserKey) == null
                val needRelation = getCachedRelation(rule.forumName, initialUserKey) == null
                if (!needGlobal && !needRelation) return@withPermit

                val gen = cacheGeneration.get()
                val rootJob = inspectRootJob
                val result = try {
                    withContext(Dispatchers.IO + rootJob) {
                        CsShieldInspector.fetchInspectData(
                            forumName = rule.forumName,
                            hintForumId = forumId,
                            portraitRaw = cleanPid,
                            userNameRaw = cleanName,
                            fallbackUid = uid,
                            needGlobal = needGlobal,
                            needRelation = needRelation
                        )
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: ShieldRateLimitException) {
                    val streak = consecutiveRateLimits.incrementAndGet()
                    val delaySec = when (min(streak, 3)) {
                        1 -> 15L
                        2 -> 30L
                        else -> 60L
                    }
                    backoffUntilMs = System.currentTimeMillis() + delaySec * 1000L
                    return@withPermit
                } catch (_: Throwable) {
                    return@withPermit
                }

                // 若在途期间用户执行过清空缓存，丢弃旧结果，防止幽灵写回
                if (cacheGeneration.get() != gen) return@withPermit

                val hasUseful = result.globalProfile != null || result.forumRelation != null
                if (hasUseful) {
                    consecutiveRateLimits.set(0)
                    backoffUntilMs = 0L
                }

                val canonicalKey = result.canonicalUserKey.ifEmpty { initialUserKey }
                if (canonicalKey.isNotEmpty() && canonicalKey != initialUserKey) {
                    aliasMap[initialUserKey] = canonicalKey
                }
                if (result.resolvedPortrait.isNotEmpty()) {
                    if (cleanName.isNotEmpty()) aliasMap["un:$cleanName"] = result.resolvedPortrait
                    if (result.resolvedUid > 0L) aliasMap["uid:${result.resolvedUid}"] = result.resolvedPortrait
                }

                result.globalProfile?.let { gp ->
                    globalCache[gp.userKey] = gp
                    ioScope.launch {
                        runCatching { database?.cacheDao()?.upsertGlobal(gp.toEntity()) }
                    }
                }
                result.forumRelation?.let { rel ->
                    relationCache[rel.relationKey] = rel
                    ioScope.launch {
                        runCatching { database?.cacheDao()?.upsertRelation(rel.toEntity()) }
                    }
                }

                if (hasUseful) {
                    _cachedCountFlow.value = globalCache.size()
                    _userUpdateFlow.tryEmit(initialUserKey)
                    if (canonicalKey != initialUserKey) {
                        _userUpdateFlow.tryEmit(canonicalKey)
                    }
                    _userUpdateFlow.tryEmit("${rule.forumName}::$initialUserKey")
                    if (canonicalKey != initialUserKey) {
                        _userUpdateFlow.tryEmit("${rule.forumName}::$canonicalKey")
                    }
                }

                delay(180L)
            }
        } finally {
            inFlightKeys.remove(flightKey)
        }
    }

    fun updateConfig(
        debounceDisk: Boolean = false,
        transform: (CsShieldConfig) -> CsShieldConfig
    ) {
        var latestCompiled: CompiledShieldState? = null
        _configFlow.update { current ->
            val compiled = CsShieldRuleEngine.compileState(transform(current))
            latestCompiled = compiled
            compiled.config
        }
        val snapshot = latestCompiled ?: return
        _compiledFlow.value = snapshot
        persistConfig(snapshot.config, debounceDisk = debounceDisk)
    }

    private fun persistConfig(cfg: CsShieldConfig, debounceDisk: Boolean) {
        val sp = prefs ?: return
        if (!debounceDisk) {
            pendingDiskSaveJob?.cancel()
            runCatching {
                sp.edit().putString(KEY_CONFIG_JSON, json.encodeToString(cfg)).apply()
            }
            return
        }
        pendingDiskSaveJob?.cancel()
        pendingDiskSaveJob = ioScope.launch {
            delay(250L)
            val currentCfg = _configFlow.value
            runCatching {
                sp.edit().putString(KEY_CONFIG_JSON, json.encodeToString(currentCfg)).apply()
            }
        }
    }

    fun isWhitelisted(
        portrait: String?,
        userName: String?,
        uid: Long = 0L,
        forumName: String? = null,
        compiled: CompiledShieldState = _compiledFlow.value
    ): Boolean {
        val cleanPid = CsShieldRuleEngine.cleanPortrait(portrait)
        val cleanName = CsShieldRuleEngine.sanitizeUserName(userName)
        val nb = CsShieldRuleEngine.normalizeBarName(forumName)
        val ruleWl = if (nb.isNotEmpty()) {
            compiled.rulesByForum[nb]?.whitelist ?: compiled.globalWhitelist
        } else {
            compiled.globalWhitelist
        }
        return ruleWl.matches(cleanPid, cleanName, uid)
    }

    fun addToWhitelist(token: String, forumName: String? = null): String {
        val sanitized = CsShieldRuleEngine.sanitizeWhitelistToken(token)
        if (sanitized.isEmpty()) return ""
        val nb = CsShieldRuleEngine.normalizeBarName(forumName)
        updateConfig { cfg ->
            val prof = if (nb.isNotEmpty()) cfg.forumProfiles[nb] else null
            if (nb.isNotEmpty() && prof?.useCustomRules == true) {
                val nextProf = prof.copy(whitelist = prof.whitelist + sanitized)
                cfg.copy(forumProfiles = cfg.forumProfiles + (nb to nextProf))
            } else {
                cfg.copy(whitelist = cfg.whitelist + sanitized)
            }
        }
        return sanitized
    }

    fun addUserToWhitelist(
        portrait: String?,
        userName: String?,
        uid: Long = 0L,
        forumName: String? = null
    ): String {
        val entry = CsShieldRuleEngine.buildWhitelistEntry(portrait, userName, uid)
        if (entry.isEmpty()) return ""
        return addToWhitelist(entry, forumName = forumName)
    }

    fun toggleUserWhitelist(
        portrait: String?,
        userName: String?,
        uid: Long = 0L,
        forumName: String? = null
    ): Boolean {
        val cleanPid = CsShieldRuleEngine.cleanPortrait(portrait)
        val cleanName = CsShieldRuleEngine.sanitizeUserName(userName)
        val entry = CsShieldRuleEngine.buildWhitelistEntry(cleanPid, cleanName, uid)
        if (entry.isEmpty()) return false

        val nb = CsShieldRuleEngine.normalizeBarName(forumName)
        val currentlyWhitelisted = isWhitelisted(cleanPid, cleanName, uid, forumName = nb)
        updateConfig { cfg ->
            if (currentlyWhitelisted) {
                val filteredGlobal = cfg.whitelist.filterNot {
                    CsShieldRuleEngine.whitelistEntryMatches(it, cleanPid, cleanName, uid)
                }
                val updatedProfiles = cfg.forumProfiles.mapValues { (_, prof) ->
                    if (prof.whitelist.isEmpty()) prof
                    else prof.copy(whitelist = prof.whitelist.filterNot {
                        CsShieldRuleEngine.whitelistEntryMatches(it, cleanPid, cleanName, uid)
                    })
                }
                cfg.copy(whitelist = filteredGlobal, forumProfiles = updatedProfiles)
            } else {
                val prof = if (nb.isNotEmpty()) cfg.forumProfiles[nb] else null
                if (nb.isNotEmpty() && prof?.useCustomRules == true) {
                    val nextProf = prof.copy(whitelist = prof.whitelist + entry)
                    cfg.copy(forumProfiles = cfg.forumProfiles + (nb to nextProf))
                } else {
                    cfg.copy(whitelist = cfg.whitelist + entry)
                }
            }
        }
        return !currentlyWhitelisted
    }

    fun clearCache() {
        cacheGeneration.incrementAndGet()
        inspectRootJob.cancel()
        inspectRootJob = SupervisorJob()
        globalCache.clear()
        relationCache.clear()
        aliasMap.clear()
        inFlightKeys.clear()
        consecutiveRateLimits.set(0)
        backoffUntilMs = 0L
        _cachedCountFlow.value = 0
        _cacheGenFlow.update { it + 1 }
        _userUpdateFlow.tryEmit("*")
        ioScope.launch {
            runCatching {
                database?.cacheDao()?.apply {
                    clearAllGlobal()
                    clearAllRelations()
                }
            }
        }
    }

    fun exportConfigJson(): String = json.encodeToString(_configFlow.value)

    fun importConfigJson(rawJson: String): Result<CsShieldConfig> = runCatching {
        val decoded = json.decodeFromString<CsShieldConfig>(rawJson.trim())
        val compiled = CsShieldRuleEngine.compileState(decoded)
        _configFlow.value = compiled.config
        _compiledFlow.value = compiled
        persistConfig(compiled.config, debounceDisk = false)
        compiled.config
    }

    private fun UserGlobalProfile.toEntity(): CsShieldGlobalProfileEntity {
        return CsShieldGlobalProfileEntity(
            userKey = userKey,
            uid = uid,
            portrait = portrait,
            userName = userName,
            tbAgeYears = tbAgeYears,
            followedCount = followedCount,
            followedBarsJson = json.encodeToString(followedBars),
            recentPostBarsJson = json.encodeToString(recentPostBars),
            profileHidden = profileHidden,
            fetchedAt = fetchedAt
        )
    }

    private fun CsShieldGlobalProfileEntity.toDomain(): UserGlobalProfile {
        val bars = runCatching {
            json.decodeFromString<List<FollowedBarEntry>>(followedBarsJson)
        }.getOrDefault(emptyList())
        val recents = runCatching {
            json.decodeFromString<List<String>>(recentPostBarsJson)
        }.getOrDefault(emptyList())
        return UserGlobalProfile(
            userKey = userKey,
            uid = uid,
            portrait = portrait,
            userName = userName,
            tbAgeYears = tbAgeYears,
            followedCount = followedCount,
            followedBars = bars,
            recentPostBars = recents,
            profileHidden = profileHidden,
            fetchedAt = fetchedAt
        )
    }

    private fun UserForumRelation.toEntity(): CsShieldForumRelationEntity {
        return CsShieldForumRelationEntity(
            relationKey = relationKey,
            forumName = forumName,
            userKey = userKey,
            forumId = forumId,
            uid = uid,
            portrait = portrait,
            isFollow = isFollow,
            followDays = followDays,
            signDays = signDays,
            barLevel = barLevel,
            fetchedAt = fetchedAt
        )
    }

    private fun CsShieldForumRelationEntity.toDomain(): UserForumRelation {
        return UserForumRelation(
            relationKey = relationKey,
            forumName = forumName,
            userKey = userKey,
            forumId = forumId,
            uid = uid,
            portrait = portrait,
            isFollow = isFollow,
            followDays = followDays,
            signDays = signDays,
            barLevel = barLevel,
            fetchedAt = fetchedAt
        )
    }
}
