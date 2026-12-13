package com.huanchengfly.tieba.post.ui.page.settings.shield

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.Button
import androidx.compose.material.ButtonDefaults
import androidx.compose.material.Divider
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedButton
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.Slider
import androidx.compose.material.Switch
import androidx.compose.material.Text
import androidx.compose.material.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.huanchengfly.tieba.post.shield.CsShieldManager
import com.huanchengfly.tieba.post.shield.CsShieldRuleEngine
import com.huanchengfly.tieba.post.shield.FOLLOW_DAYS_PRESETS
import com.huanchengfly.tieba.post.shield.ForumRuleProfile
import com.huanchengfly.tieba.post.shield.PRESET_BANNED_POOL
import com.huanchengfly.tieba.post.ui.common.theme.compose.ExtendedTheme
import com.huanchengfly.tieba.post.ui.page.ProvideNavigator
import com.huanchengfly.tieba.post.ui.widgets.compose.BackNavigationIcon
import com.huanchengfly.tieba.post.ui.widgets.compose.MyScaffold
import com.huanchengfly.tieba.post.ui.widgets.compose.TitleCentredToolbar
import com.ramcosta.composedestinations.annotation.Destination
import com.ramcosta.composedestinations.navigation.DestinationsNavigator
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Destination
@Composable
fun CsShieldSettingsPage(
    focusForum: String = "",
    navigator: DestinationsNavigator
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val cfg by CsShieldManager.configFlow.collectAsState()
    val cachedCount by CsShieldManager.cachedCountFlow.collectAsState()

    val normalizedFocus = remember(focusForum) { CsShieldRuleEngine.normalizeBarName(focusForum) }
    var selectedScope by rememberSaveable(normalizedFocus) {
        mutableStateOf(
            if (normalizedFocus.isNotEmpty() && cfg.targetBars.contains(normalizedFocus)) {
                normalizedFocus
            } else ""
        )
    }
    if (selectedScope.isNotEmpty() && !cfg.targetBars.contains(selectedScope)) {
        selectedScope = ""
    }

    val isForumScope = selectedScope.isNotEmpty()
    val forumProfile = if (isForumScope) cfg.forumProfiles[selectedScope] else null
    val isCustomForumEnabled = isForumScope && (forumProfile?.useCustomRules == true)

    val activeBannedMode = forumProfile?.bannedBarsMode ?: "extend"
    val activeBannedBars = if (isCustomForumEnabled) forumProfile!!.bannedBars else cfg.bannedBars
    val activeMinDays = if (isCustomForumEnabled) forumProfile!!.minFollowDays else cfg.minFollowDays
    val activeBlockUnfollowed = if (isCustomForumEnabled) forumProfile!!.blockUnfollowed else cfg.blockUnfollowed
    val activeMinLevel = if (isCustomForumEnabled) forumProfile!!.minLevel else cfg.minLevel
    val activeDisplayMode = if (isCustomForumEnabled) forumProfile!!.displayMode else cfg.displayMode
    val activePolicy = if (isCustomForumEnabled) forumProfile!!.hiddenProfilePolicy else cfg.hiddenProfilePolicy
    val activeShowCleanBadge = if (isCustomForumEnabled) forumProfile!!.showCleanBadge else cfg.showCleanBadge
    val activeWhitelist = if (isCustomForumEnabled) forumProfile!!.whitelist else cfg.whitelist

    var newTargetInput by remember { mutableStateOf("") }
    var newBannedInput by remember { mutableStateOf("") }
    var newWlInput by remember { mutableStateOf("") }
    var daysText by remember(selectedScope) { mutableStateOf(activeMinDays.toString()) }
    var sliderDays by remember(selectedScope, activeMinDays) {
        mutableFloatStateOf(activeMinDays.coerceIn(0, 730).toFloat())
    }
    var sliderLevel by remember(selectedScope, activeMinLevel) {
        mutableFloatStateOf(activeMinLevel.toFloat())
    }
    var jsonText by remember { mutableStateOf("") }
    var showJsonEditor by remember { mutableStateOf(false) }

    LaunchedEffect(selectedScope, activeMinDays) {
        if (daysText.isEmpty() && activeMinDays == 0) return@LaunchedEffect
        if (daysText != activeMinDays.toString()) {
            daysText = activeMinDays.toString()
        }
        sliderDays = activeMinDays.coerceIn(0, 730).toFloat()
    }

    fun mutateActiveRule(
        debounceDisk: Boolean = false,
        editGlobal: (com.huanchengfly.tieba.post.shield.CsShieldConfig) -> com.huanchengfly.tieba.post.shield.CsShieldConfig,
        editForum: (ForumRuleProfile) -> ForumRuleProfile
    ) {
        CsShieldManager.updateConfig(debounceDisk = debounceDisk) { cur ->
            if (!isForumScope) {
                editGlobal(cur)
            } else {
                val base = cur.forumProfiles[selectedScope]
                    ?: CsShieldRuleEngine.cloneFromGlobal(cur, useCustomRules = true)
                val updated = editForum(base.copy(useCustomRules = true))
                cur.copy(forumProfiles = cur.forumProfiles + (selectedScope to updated))
            }
        }
    }

    ProvideNavigator(navigator = navigator) {
        MyScaffold(
            backgroundColor = Color.Transparent,
            topBar = {
                TitleCentredToolbar(
                    title = {
                        Text(
                            text = "🛡️ 贴吧净网盾 v3.1",
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.h6
                        )
                    },
                    navigationIcon = {
                        BackNavigationIcon(onBackPressed = { navigator.navigateUp() })
                    }
                )
            }
        ) { paddingValues ->
            Column(
                modifier = Modifier
                    .padding(paddingValues)
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // 0. 档案切换胶囊栏（全局默认 + 各生效贴吧独立规则）
                ShieldSectionCard {
                    SectionTitle("规则档案（全局默认 / 分吧独立）")
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        ShieldTagChip(
                            label = "🌐 全局默认",
                            selected = selectedScope.isEmpty(),
                            activeColor = ExtendedTheme.colors.primary,
                            showDelete = false,
                            onClick = { selectedScope = "" },
                            onDelete = {}
                        )
                        cfg.targetBars.forEach { bar ->
                            val hasCustom = cfg.forumProfiles[bar]?.useCustomRules == true
                            ShieldTagChip(
                                label = if (hasCustom) "${bar}吧 · 独立" else "${bar}吧",
                                selected = selectedScope == bar,
                                activeColor = ExtendedTheme.colors.primary,
                                showDelete = false,
                                onClick = { selectedScope = bar },
                                onDelete = {}
                            )
                        }
                    }
                    if (normalizedFocus.isNotEmpty() && !cfg.targetBars.contains(normalizedFocus)) {
                        Spacer(modifier = Modifier.height(8.dp))
                        OutlinedButton(
                            onClick = {
                                CsShieldManager.updateConfig { cur ->
                                    cur.copy(targetBars = cur.targetBars + normalizedFocus)
                                }
                                selectedScope = normalizedFocus
                                Toast.makeText(context, "已启用「${normalizedFocus}吧」净网盾", Toast.LENGTH_SHORT).show()
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("+ 将「${normalizedFocus}吧」加入生效贴吧并配置")
                        }
                    }
                    if (isForumScope) {
                        Spacer(modifier = Modifier.height(10.dp))
                        Divider()
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "为「${selectedScope}吧」启用独立规则",
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 13.5.sp,
                                    color = ExtendedTheme.colors.text
                                )
                                Text(
                                    text = if (isCustomForumEnabled) "当前仅作用于本吧，未修改项与全局隔离"
                                    else "当前继承「全局默认」规则，开启即可克隆并单独调整",
                                    fontSize = 11.5.sp,
                                    color = ExtendedTheme.colors.textSecondary
                                )
                            }
                            Switch(
                                checked = isCustomForumEnabled,
                                onCheckedChange = { checked ->
                                    CsShieldManager.updateConfig { cur ->
                                        val existing = cur.forumProfiles[selectedScope]
                                        val nextProf = if (checked) {
                                            existing?.copy(useCustomRules = true)
                                                ?: CsShieldRuleEngine.cloneFromGlobal(cur, useCustomRules = true)
                                        } else {
                                            (existing ?: CsShieldRuleEngine.cloneFromGlobal(cur, useCustomRules = false))
                                                .copy(useCustomRules = false)
                                        }
                                        cur.copy(forumProfiles = cur.forumProfiles + (selectedScope to nextProf))
                                    }
                                }
                            )
                        }
                    }
                }

                // 1. 总开关 & Room 双层缓存状态（全局面板下展示）
                if (!isForumScope) {
                    ShieldSectionCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "启用净网盾自动审查",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 15.sp,
                                    color = ExtendedTheme.colors.text
                                )
                                Text(
                                    text = "本地 Room 已缓存 $cachedCount 人（全贴吧共享） · 改规则 0ms 重算",
                                    fontSize = 12.sp,
                                    color = ExtendedTheme.colors.textSecondary
                                )
                            }
                            Switch(
                                checked = cfg.enabled,
                                onCheckedChange = { checked ->
                                    CsShieldManager.updateConfig { it.copy(enabled = checked) }
                                }
                            )
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        OutlinedButton(
                            onClick = {
                                CsShieldManager.clearCache()
                                Toast.makeText(context, "已清空本地画像缓存，返回列表将重新审查", Toast.LENGTH_SHORT).show()
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("清空 Room 缓存并重新审查")
                        }
                    }

                    // 2. 生效贴吧管理
                    ShieldSectionCard {
                        SectionTitle("生效贴吧（进入这些吧时自动开启过滤）")
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            cfg.targetBars.forEach { bar ->
                                ShieldTagChip(
                                    label = "${bar}吧",
                                    selected = true,
                                    activeColor = ExtendedTheme.colors.primary,
                                    showDelete = cfg.targetBars.size > 1,
                                    onClick = { selectedScope = bar },
                                    onDelete = {
                                        CsShieldManager.updateConfig {
                                            it.copy(targetBars = it.targetBars.filterNot { b -> b == bar })
                                        }
                                    }
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        AddInputBar(
                            value = newTargetInput,
                            onValueChange = { newTargetInput = it },
                            placeholder = "输入贴吧名，如 csgo",
                            buttonText = "+ 添加",
                            onAdd = {
                                val nb = CsShieldRuleEngine.normalizeBarName(newTargetInput)
                                if (nb.isNotEmpty()) {
                                    CsShieldManager.updateConfig { it.copy(targetBars = it.targetBars + nb) }
                                    newTargetInput = ""
                                }
                            }
                        )
                    }
                }

                // 若当前选定某吧但未开启独立规则，展示当前继承摘要与一键定制按钮
                if (isForumScope && !isCustomForumEnabled) {
                    ShieldSectionCard {
                        SectionTitle("「${selectedScope}吧」当前生效配置（来自全局默认）")
                        Text(
                            text = "• 屏蔽贴吧：${cfg.bannedBars.joinToString(" / ").ifEmpty { "无" }}（自动豁免本吧）\n" +
                                "• 关注天数门槛：${if (cfg.minFollowDays == 0) "关闭" else "< ${cfg.minFollowDays} 天"}（未关注: ${if (cfg.blockUnfollowed) "拦截" else "放行"}）\n" +
                                "• 等级门槛：${if (cfg.minLevel == 0) "关闭" else "< ${cfg.minLevel} 级"}\n" +
                                "• 锁主页策略：${cfg.hiddenProfilePolicy} · 展示方式：${if (cfg.displayMode == "hide") "彻底隐藏" else "折叠灰条"}",
                            fontSize = 12.5.sp,
                            color = ExtendedTheme.colors.textSecondary,
                            lineHeight = 19.sp
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Button(
                            onClick = {
                                CsShieldManager.updateConfig { cur ->
                                    val cloned = CsShieldRuleEngine.cloneFromGlobal(cur, useCustomRules = true)
                                    cur.copy(forumProfiles = cur.forumProfiles + (selectedScope to cloned))
                                }
                            },
                            colors = ButtonDefaults.buttonColors(
                                backgroundColor = ExtendedTheme.colors.primary,
                                contentColor = Color.White
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("为「${selectedScope}吧」开启独立规则")
                        }
                    }
                } else {
                    // 3. 成分黑名单贴吧胶囊池
                    ShieldSectionCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            SectionTitle(
                                if (isForumScope) "「${selectedScope}吧」黑名单贴吧" else "成分黑名单贴吧（点击胶囊一键启停）"
                            )
                            Text(
                                text = "恢复预设",
                                color = ExtendedTheme.colors.primary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(4.dp))
                                    .clickable {
                                        CsShieldManager.updateConfig {
                                            it.copy(bannedPool = PRESET_BANNED_POOL + it.bannedPool)
                                        }
                                    }
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                        if (isForumScope) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.padding(bottom = 6.dp)
                            ) {
                                ShieldTagChip(
                                    label = "追加全局 (+extend)",
                                    selected = activeBannedMode == "extend",
                                    activeColor = ExtendedTheme.colors.primary,
                                    showDelete = false,
                                    onClick = {
                                        mutateActiveRule(
                                            editGlobal = { it },
                                            editForum = { it.copy(bannedBarsMode = "extend") }
                                        )
                                    },
                                    onDelete = {}
                                )
                                ShieldTagChip(
                                    label = "完全独立 (replace)",
                                    selected = activeBannedMode == "replace",
                                    activeColor = ExtendedTheme.colors.primary,
                                    showDelete = false,
                                    onClick = {
                                        mutateActiveRule(
                                            editGlobal = { it },
                                            editForum = { it.copy(bannedBarsMode = "replace") }
                                        )
                                    },
                                    onDelete = {}
                                )
                            }
                            if (activeBannedMode == "extend" && cfg.bannedBars.isNotEmpty()) {
                                Text(
                                    text = "已继承全局黑名单：${cfg.bannedBars.joinToString("、") { "${it}吧" }}",
                                    fontSize = 11.5.sp,
                                    color = ExtendedTheme.colors.textSecondary,
                                    modifier = Modifier.padding(bottom = 6.dp)
                                )
                            }
                        } else {
                            Text(
                                text = "命中对方关注列表、个人名片高阶荣誉或近期回帖即拦截（自动豁免所在本吧）",
                                fontSize = 11.5.sp,
                                color = ExtendedTheme.colors.textSecondary
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                        }
                        val activeSet = remember(activeBannedBars) { activeBannedBars.toHashSet() }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            cfg.bannedPool.forEach { bar ->
                                val isActive = activeSet.contains(bar)
                                ShieldTagChip(
                                    label = if (isActive) "✓ ${bar}吧" else "${bar}吧",
                                    selected = isActive,
                                    activeColor = Color(0xFFDC2626),
                                    showDelete = !isForumScope,
                                    onClick = {
                                        mutateActiveRule(
                                            editGlobal = { cur ->
                                                val nextBanned = if (isActive) {
                                                    cur.bannedBars.filterNot { it == bar }
                                                } else {
                                                    cur.bannedBars + bar
                                                }
                                                cur.copy(bannedBars = nextBanned)
                                            },
                                            editForum = { prof ->
                                                val nextBanned = if (isActive) {
                                                    prof.bannedBars.filterNot { it == bar }
                                                } else {
                                                    prof.bannedBars + bar
                                                }
                                                prof.copy(bannedBars = nextBanned)
                                            }
                                        )
                                    },
                                    onDelete = {
                                        CsShieldManager.updateConfig { cur ->
                                            cur.copy(
                                                bannedPool = cur.bannedPool.filterNot { it == bar },
                                                bannedBars = cur.bannedBars.filterNot { it == bar }
                                            )
                                        }
                                    }
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        AddInputBar(
                            value = newBannedInput,
                            onValueChange = { newBannedInput = it },
                            placeholder = "添加屏蔽贴吧，如 某某吧",
                            buttonText = "+ 添加",
                            onAdd = {
                                val nb = CsShieldRuleEngine.normalizeBarName(newBannedInput)
                                if (nb.isNotEmpty()) {
                                    CsShieldManager.updateConfig { cur ->
                                        val withPool = cur.copy(bannedPool = cur.bannedPool + nb)
                                        if (!isForumScope) {
                                            withPool.copy(bannedBars = withPool.bannedBars + nb)
                                        } else {
                                            val base = withPool.forumProfiles[selectedScope]
                                                ?: CsShieldRuleEngine.cloneFromGlobal(withPool, useCustomRules = true)
                                            val nextProf = base.copy(useCustomRules = true, bannedBars = base.bannedBars + nb)
                                            withPool.copy(forumProfiles = withPool.forumProfiles + (selectedScope to nextProf))
                                        }
                                    }
                                    newBannedInput = ""
                                }
                            }
                        )
                    }

                    // 4. 关注本吧最低天数自由调节 + 未关注路人开关
                    ShieldSectionCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            SectionTitle("关注本吧最低天数（0 = 关闭）")
                            val previewDays = sliderDays.roundToInt()
                            Text(
                                text = if (activeMinDays == 0 && previewDays == 0) "已关闭"
                                else "< $previewDays 天屏蔽",
                                color = ExtendedTheme.colors.primary,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp
                            )
                        }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            FOLLOW_DAYS_PRESETS.forEach { (label, value) ->
                                ShieldTagChip(
                                    label = label,
                                    selected = activeMinDays == value,
                                    activeColor = ExtendedTheme.colors.primary,
                                    showDelete = false,
                                    onClick = {
                                        daysText = value.toString()
                                        sliderDays = value.coerceIn(0, 730).toFloat()
                                        mutateActiveRule(
                                            editGlobal = { it.copy(minFollowDays = value) },
                                            editForum = { it.copy(minFollowDays = value) }
                                        )
                                    },
                                    onDelete = {}
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Slider(
                                value = sliderDays,
                                onValueChange = { v ->
                                    sliderDays = v
                                    daysText = v.roundToInt().toString()
                                },
                                onValueChangeFinished = {
                                    val finalDays = sliderDays.roundToInt()
                                    mutateActiveRule(
                                        editGlobal = { it.copy(minFollowDays = finalDays) },
                                        editForum = { it.copy(minFollowDays = finalDays) }
                                    )
                                },
                                valueRange = 0f..730f,
                                modifier = Modifier.weight(1f)
                            )
                            OutlinedTextField(
                                value = daysText,
                                onValueChange = { raw ->
                                    val digits = raw.filter { it.isDigit() }.take(4)
                                    daysText = digits
                                    val parsed = if (digits.isEmpty()) 0 else digits.toIntOrNull()
                                    if (parsed != null) {
                                        sliderDays = parsed.coerceIn(0, 730).toFloat()
                                        mutateActiveRule(
                                            debounceDisk = true,
                                            editGlobal = { it.copy(minFollowDays = parsed) },
                                            editForum = { it.copy(minFollowDays = parsed) }
                                        )
                                    }
                                },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                colors = TextFieldDefaults.outlinedTextFieldColors(
                                    textColor = ExtendedTheme.colors.text
                                ),
                                modifier = Modifier.width(86.dp)
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "同时拦截「未关注本吧(0天)」路人",
                                    fontSize = 13.sp,
                                    color = if (activeMinDays > 0) ExtendedTheme.colors.textSecondary else ExtendedTheme.colors.text
                                )
                                if (activeMinDays > 0) {
                                    Text(
                                        text = "最低关注天数 > 0 时未关注(0天)将自动拦截",
                                        fontSize = 11.sp,
                                        color = ExtendedTheme.colors.textSecondary
                                    )
                                }
                            }
                            Switch(
                                checked = if (activeMinDays > 0) true else activeBlockUnfollowed,
                                enabled = activeMinDays == 0,
                                onCheckedChange = { checked ->
                                    mutateActiveRule(
                                        editGlobal = { it.copy(blockUnfollowed = checked) },
                                        editForum = { it.copy(blockUnfollowed = checked) }
                                    )
                                }
                            )
                        }
                    }

                    // 5. 本吧最低等级自由调节
                    ShieldSectionCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            SectionTitle("本吧最低等级（0 = 关闭等级拦截）")
                            val previewLevel = sliderLevel.roundToInt()
                            Text(
                                text = if (previewLevel == 0) "已关闭" else "< $previewLevel 级屏蔽",
                                color = ExtendedTheme.colors.primary,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp
                            )
                        }
                        Slider(
                            value = sliderLevel,
                            onValueChange = { v -> sliderLevel = v },
                            onValueChangeFinished = {
                                val finalLv = sliderLevel.roundToInt()
                                mutateActiveRule(
                                    editGlobal = { it.copy(minLevel = finalLv) },
                                    editForum = { it.copy(minLevel = finalLv) }
                                )
                            },
                            valueRange = 0f..18f,
                            steps = 17
                        )
                    }

                    // 6. 锁主页策略、展示方式与绿标开关
                    ShieldSectionCard {
                        SectionTitle("屏蔽展示方式")
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ShieldTagChip(
                                label = "折叠成灰条(可展开)",
                                selected = activeDisplayMode == "fold",
                                activeColor = ExtendedTheme.colors.primary,
                                showDelete = false,
                                onClick = {
                                    mutateActiveRule(
                                        editGlobal = { it.copy(displayMode = "fold") },
                                        editForum = { it.copy(displayMode = "fold") }
                                    )
                                },
                                onDelete = {}
                            )
                            ShieldTagChip(
                                label = "彻底物理隐藏",
                                selected = activeDisplayMode == "hide",
                                activeColor = ExtendedTheme.colors.primary,
                                showDelete = false,
                                onClick = {
                                    mutateActiveRule(
                                        editGlobal = { it.copy(displayMode = "hide") },
                                        editForum = { it.copy(displayMode = "hide") }
                                    )
                                },
                                onDelete = {}
                            )
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                        SectionTitle("锁主页隐藏关注列表策略")
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            listOf(
                                "warn" to "贴⚠️隐藏成分标",
                                "block" to "宁杀错一并屏蔽",
                                "allow" to "直接放行"
                            ).forEach { (key, title) ->
                                ShieldTagChip(
                                    label = title,
                                    selected = activePolicy == key,
                                    activeColor = ExtendedTheme.colors.primary,
                                    showDelete = false,
                                    onClick = {
                                        mutateActiveRule(
                                            editGlobal = { it.copy(hiddenProfilePolicy = key) },
                                            editForum = { it.copy(hiddenProfilePolicy = key) }
                                        )
                                    },
                                    onDelete = {}
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "已关注吧友旁显示「关注X天」绿标",
                                fontSize = 13.sp,
                                color = ExtendedTheme.colors.text
                            )
                            Switch(
                                checked = activeShowCleanBadge,
                                onCheckedChange = { checked ->
                                    mutateActiveRule(
                                        editGlobal = { it.copy(showCleanBadge = checked) },
                                        editForum = { it.copy(showCleanBadge = checked) }
                                    )
                                }
                            )
                        }
                    }

                    // 7. 白名单管理 + JSON 互通
                    ShieldSectionCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            SectionTitle(
                                if (isForumScope) "本吧额外白名单（叠加全局）" else "全局白名单（长按帖子/回复可一键加白）"
                            )
                            if (!isForumScope) {
                                Text(
                                    text = if (showJsonEditor) "收起 JSON" else "JSON 互通",
                                    color = ExtendedTheme.colors.primary,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(4.dp))
                                        .clickable {
                                            showJsonEditor = !showJsonEditor
                                            if (showJsonEditor) {
                                                jsonText = CsShieldManager.exportConfigJson()
                                            }
                                        }
                                        .padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                        if (activeWhitelist.isEmpty()) {
                            Text(
                                text = "暂无白名单用户",
                                fontSize = 12.sp,
                                color = ExtendedTheme.colors.textSecondary
                            )
                        } else {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                activeWhitelist.forEach { token ->
                                    ShieldTagChip(
                                        label = CsShieldRuleEngine.formatWhitelistChipLabel(token),
                                        selected = true,
                                        activeColor = Color(0xFF059669),
                                        showDelete = true,
                                        onClick = {},
                                        onDelete = {
                                            mutateActiveRule(
                                                editGlobal = { cur -> cur.copy(whitelist = cur.whitelist.filterNot { it == token }) },
                                                editForum = { prof -> prof.copy(whitelist = prof.whitelist.filterNot { it == token }) }
                                            )
                                        }
                                    )
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        AddInputBar(
                            value = newWlInput,
                            onValueChange = { newWlInput = it },
                            placeholder = "输入 portrait / uid:xxx / 昵称",
                            buttonText = "+ 加白",
                            onAdd = {
                                val added = CsShieldManager.addToWhitelist(
                                    newWlInput,
                                    forumName = if (isForumScope) selectedScope else null
                                )
                                if (added.isNotEmpty()) {
                                    newWlInput = ""
                                } else {
                                    Toast.makeText(context, "无效白名单标识", Toast.LENGTH_SHORT).show()
                                }
                            }
                        )

                        if (!isForumScope && showJsonEditor) {
                            Spacer(modifier = Modifier.height(10.dp))
                            Divider()
                            Spacer(modifier = Modifier.height(8.dp))
                            OutlinedTextField(
                                value = jsonText,
                                onValueChange = { jsonText = it },
                                label = { Text("配置 JSON（兼容 v2.1 / v3.0 / v3.1）") },
                                maxLines = 8,
                                colors = TextFieldDefaults.outlinedTextFieldColors(
                                    textColor = ExtendedTheme.colors.text
                                ),
                                modifier = Modifier.fillMaxWidth()
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(
                                    onClick = {
                                        val exported = CsShieldManager.exportConfigJson()
                                        jsonText = exported
                                        clipboard.setText(AnnotatedString(exported))
                                        Toast.makeText(context, "已复制配置 JSON 到剪贴板", Toast.LENGTH_SHORT).show()
                                    },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("复制导出")
                                }
                                Button(
                                    onClick = {
                                        CsShieldManager.importConfigJson(jsonText)
                                            .onSuccess {
                                                Toast.makeText(context, "导入成功，规则已 0ms 生效", Toast.LENGTH_SHORT).show()
                                            }
                                            .onFailure {
                                                Toast.makeText(context, "JSON 解析失败: ${it.message}", Toast.LENGTH_SHORT).show()
                                            }
                                    },
                                    colors = ButtonDefaults.buttonColors(
                                        backgroundColor = ExtendedTheme.colors.primary,
                                        contentColor = Color.White
                                    ),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("导入应用")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ShieldSectionCard(
    content: @Composable () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(ExtendedTheme.colors.card)
            .padding(14.dp)
    ) {
        content()
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text = text,
        fontWeight = FontWeight.SemiBold,
        fontSize = 13.5.sp,
        color = ExtendedTheme.colors.text,
        modifier = Modifier.padding(bottom = 6.dp)
    )
}

@Composable
private fun ShieldTagChip(
    label: String,
    selected: Boolean,
    activeColor: Color,
    showDelete: Boolean,
    onClick: () -> Unit,
    onDelete: () -> Unit
) {
    val bgColor = if (selected) activeColor.copy(alpha = 0.14f) else ExtendedTheme.colors.chip
    val borderColor = if (selected) activeColor else ExtendedTheme.colors.textSecondary.copy(alpha = 0.25f)
    val textColor = if (selected) activeColor else ExtendedTheme.colors.textSecondary

    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(bgColor)
            .border(1.dp, borderColor, RoundedCornerShape(999.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = textColor
        )
        if (showDelete) {
            Text(
                text = "×",
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                color = textColor.copy(alpha = 0.85f),
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .clickable(onClick = onDelete)
                    .padding(horizontal = 2.dp)
            )
        }
    }
}

@Composable
private fun AddInputBar(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    buttonText: String,
    onAdd: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            placeholder = { Text(placeholder, fontSize = 12.sp) },
            singleLine = true,
            colors = TextFieldDefaults.outlinedTextFieldColors(
                textColor = ExtendedTheme.colors.text
            ),
            modifier = Modifier.weight(1f)
        )
        Button(
            onClick = onAdd,
            colors = ButtonDefaults.buttonColors(
                backgroundColor = ExtendedTheme.colors.primary,
                contentColor = Color.White
            )
        ) {
            Text(buttonText, fontSize = 12.5.sp)
        }
    }
}
