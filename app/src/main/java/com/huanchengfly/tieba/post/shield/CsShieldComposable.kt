package com.huanchengfly.tieba.post.shield

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.huanchengfly.tieba.post.api.models.protos.User
import com.huanchengfly.tieba.post.ui.common.theme.compose.ExtendedTheme

@Composable
fun CsShieldBox(
    forumName: String,
    forumId: Long,
    user: User?,
    fallbackUid: Long = 0L,
    fallbackLevel: Int? = null,
    isTopPinned: Boolean = false,
    itemKey: String = "",
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    if (isTopPinned) {
        content()
        return
    }
    val compiled by CsShieldManager.compiledFlow.collectAsState()
    val rule = compiled.ruleFor(forumName)
    if (rule == null) {
        content()
        return
    }

    val context = LocalContext.current
    val cleanPid = remember(user) { CsShieldRuleEngine.cleanPortrait(user?.portrait) }
    val cleanName = remember(user) {
        CsShieldRuleEngine.sanitizeUserName(user?.nameShow?.takeIf { it.isNotBlank() } ?: user?.name)
    }
    val uid = remember(user, fallbackUid) {
        user?.id?.takeIf { it > 0L } ?: fallbackUid
    }
    val localLevel = remember(user, fallbackLevel) {
        user?.level_id?.takeIf { it > 0 } ?: fallbackLevel?.takeIf { it > 0 }
    }

    val userKey = remember(cleanPid, cleanName, uid) {
        CsShieldManager.buildUserKey(cleanPid, cleanName, uid)
    }
    val relationKey = remember(rule.forumName, userKey) {
        CsShieldManager.buildRelationKey(rule.forumName, userKey)
    }
    val cacheGen by CsShieldManager.cacheGenFlow.collectAsState()
    val userStamp by remember(userKey, relationKey) {
        CsShieldManager.observeUserStamp(userKey, relationKey)
    }.collectAsState(initial = 0L)

    LaunchedEffect(rule.forumName, forumId, cleanPid, cleanName, uid, cacheGen) {
        if (userKey.isNotEmpty()) {
            CsShieldManager.inspectIfNeeded(
                forumName = rule.forumName,
                forumId = forumId,
                portrait = cleanPid,
                userName = cleanName,
                uid = uid
            )
        }
    }

    val decision = remember(compiled, userStamp, rule.forumName, cleanPid, cleanName, uid, localLevel) {
        CsShieldManager.evaluate(
            forumName = rule.forumName,
            portrait = cleanPid,
            userName = cleanName,
            uid = uid,
            localLevel = localLevel,
            compiled = compiled
        )
    }

    if (!decision.blocked) {
        content()
        return
    }

    if (rule.displayMode == "hide") {
        return
    }

    val saveKey = remember(itemKey, relationKey, rule.forumName, uid) {
        itemKey.ifEmpty { relationKey.ifEmpty { "${rule.forumName}_$uid" } }
    }
    var expanded by rememberSaveable(saveKey) { mutableStateOf(false) }

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 4.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(ExtendedTheme.colors.textSecondary.copy(alpha = 0.08f))
                .border(
                    width = 0.8.dp,
                    color = ExtendedTheme.colors.textSecondary.copy(alpha = 0.25f),
                    shape = RoundedCornerShape(8.dp)
                )
                .padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 8.dp)
            ) {
                Text(
                    text = "🛡️ 已屏蔽 [${decision.reasons.joinToString(" · ")}]",
                    color = Color(0xFFDC2626),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "发言人: ${cleanName.ifEmpty { cleanPid.ifEmpty { if (uid > 0L) "uid:$uid" else "未知用户" } }}",
                    style = MaterialTheme.typography.caption,
                    color = ExtendedTheme.colors.textSecondary,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (expanded) "收起" else "展开",
                    color = ExtendedTheme.colors.primary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .clickable { expanded = !expanded }
                        .padding(horizontal = 4.dp, vertical = 2.dp)
                )
                val canWhitelist = cleanPid.isNotEmpty() || uid > 0L || cleanName.isNotEmpty()
                if (canWhitelist) {
                    Text(
                        text = "加白",
                        color = Color(0xFF059669),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .clickable {
                                val added = CsShieldManager.addUserToWhitelist(
                                    portrait = cleanPid,
                                    userName = cleanName,
                                    uid = uid,
                                    forumName = rule.forumName
                                )
                                if (added.isNotEmpty()) {
                                    val label = CsShieldRuleEngine.formatWhitelistChipLabel(added)
                                    Toast.makeText(context, "已加入白名单: $label", Toast.LENGTH_SHORT).show()
                                }
                            }
                            .padding(horizontal = 4.dp, vertical = 2.dp)
                    )
                }
            }
        }
        if (expanded) {
            content()
        }
    }
}

@Composable
fun CsShieldUserBadge(
    forumName: String,
    user: User?,
    fallbackUid: Long = 0L,
    modifier: Modifier = Modifier
) {
    val compiled by CsShieldManager.compiledFlow.collectAsState()
    val rule = compiled.ruleFor(forumName) ?: return

    val cleanPid = remember(user) { CsShieldRuleEngine.cleanPortrait(user?.portrait) }
    val cleanName = remember(user) {
        CsShieldRuleEngine.sanitizeUserName(user?.nameShow?.takeIf { it.isNotBlank() } ?: user?.name)
    }
    val uid = remember(user, fallbackUid) {
        user?.id?.takeIf { it > 0L } ?: fallbackUid
    }
    val userKey = remember(cleanPid, cleanName, uid) {
        CsShieldManager.buildUserKey(cleanPid, cleanName, uid)
    }
    val relationKey = remember(rule.forumName, userKey) {
        CsShieldManager.buildRelationKey(rule.forumName, userKey)
    }
    val userStamp by remember(userKey, relationKey) {
        CsShieldManager.observeUserStamp(userKey, relationKey)
    }.collectAsState(initial = 0L)

    val decision = remember(compiled, userStamp, rule.forumName, cleanPid, cleanName, uid) {
        CsShieldManager.evaluate(
            forumName = rule.forumName,
            portrait = cleanPid,
            userName = cleanName,
            uid = uid,
            localLevel = user?.level_id,
            compiled = compiled
        )
    }

    if (decision.warnText.isNotEmpty()) {
        Text(
            text = decision.warnText,
            fontSize = 10.sp,
            color = Color(0xFFD97706),
            fontWeight = FontWeight.Medium,
            modifier = modifier
                .clip(RoundedCornerShape(4.dp))
                .background(Color(0xFFFEF3C7))
                .padding(horizontal = 5.dp, vertical = 1.dp)
        )
    } else if (decision.cleanBadgeText.isNotEmpty()) {
        Text(
            text = decision.cleanBadgeText,
            fontSize = 10.sp,
            color = Color(0xFF059669),
            fontWeight = FontWeight.Medium,
            modifier = modifier
                .clip(RoundedCornerShape(4.dp))
                .background(Color(0xFFD1FAE5))
                .padding(horizontal = 5.dp, vertical = 1.dp)
        )
    }
}
