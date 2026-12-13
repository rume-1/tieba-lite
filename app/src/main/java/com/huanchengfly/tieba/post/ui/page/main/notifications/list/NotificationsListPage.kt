package com.huanchengfly.tieba.post.ui.page.main.notifications.list

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.ExperimentalMaterialApi
import androidx.compose.material.Text
import androidx.compose.material.pullrefresh.PullRefreshIndicator
import androidx.compose.material.pullrefresh.pullRefresh
import androidx.compose.material.pullrefresh.rememberPullRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.huanchengfly.tieba.post.R
import com.huanchengfly.tieba.post.api.models.MessageListBean
import com.huanchengfly.tieba.post.arch.GlobalEvent
import com.huanchengfly.tieba.post.arch.collectPartialAsState
import com.huanchengfly.tieba.post.arch.onGlobalEvent
import com.huanchengfly.tieba.post.arch.pageViewModel
import com.huanchengfly.tieba.post.ui.common.theme.compose.ExtendedTheme
import com.huanchengfly.tieba.post.ui.common.theme.compose.pullRefreshIndicator
import com.huanchengfly.tieba.post.ui.page.LocalNavigator
import com.huanchengfly.tieba.post.ui.page.destinations.SubPostsPageDestination
import com.huanchengfly.tieba.post.ui.page.destinations.ThreadPageDestination
import com.huanchengfly.tieba.post.ui.page.destinations.UserProfilePageDestination
import com.huanchengfly.tieba.post.ui.widgets.compose.Avatar
import com.huanchengfly.tieba.post.ui.widgets.compose.BlockTip
import com.huanchengfly.tieba.post.ui.widgets.compose.BlockableContent
import com.huanchengfly.tieba.post.ui.widgets.compose.Container
import com.huanchengfly.tieba.post.ui.widgets.compose.EmoticonText
import com.huanchengfly.tieba.post.ui.widgets.compose.LazyLoad
import com.huanchengfly.tieba.post.ui.widgets.compose.LoadMoreLayout
import com.huanchengfly.tieba.post.ui.widgets.compose.MyLazyColumn
import com.huanchengfly.tieba.post.ui.widgets.compose.Sizes
import com.huanchengfly.tieba.post.ui.widgets.compose.UserHeader
import com.huanchengfly.tieba.post.ui.widgets.compose.debounceClickable
import com.huanchengfly.tieba.post.utils.DateTimeUtils
import com.huanchengfly.tieba.post.utils.MainNavUtil
import com.huanchengfly.tieba.post.utils.StringUtil
import com.ramcosta.composedestinations.navigation.DestinationsNavigator
import kotlinx.collections.immutable.persistentListOf

@OptIn(ExperimentalMaterialApi::class)
@Composable
fun NotificationsListPage(
    type: NotificationsType,
    viewModel: NotificationsListViewModel = when (type) {
        NotificationsType.ReplyMe -> pageViewModel<NotificationsListUiIntent, ReplyMeListViewModel>()
        NotificationsType.AtMe -> pageViewModel<NotificationsListUiIntent, AtMeListViewModel>()
        NotificationsType.LikeMe -> pageViewModel<NotificationsListUiIntent, LikeMeListViewModel>()
    }
) {
    LazyLoad(loaded = viewModel.initialized) {
        viewModel.send(NotificationsListUiIntent.Refresh)
        viewModel.initialized = true
    }
    onGlobalEvent<GlobalEvent.Refresh>(
        filter = { it.key == MainNavUtil.ID_NOTIFICATION }
    ) {
        if (viewModel.initialized) {
            viewModel.send(NotificationsListUiIntent.Refresh)
        }
    }
    onGlobalEvent<GlobalEvent.AccountSwitched> {
        if (viewModel.initialized) {
            viewModel.send(NotificationsListUiIntent.Refresh)
        }
    }
    val context = LocalContext.current
    val navigator = LocalNavigator.current
    val isRefreshing by viewModel.uiState.collectPartialAsState(
        prop1 = NotificationsListUiState::isRefreshing,
        initial = false
    )
    val isLoadingMore by viewModel.uiState.collectPartialAsState(
        prop1 = NotificationsListUiState::isLoadingMore,
        initial = false
    )
    val hasMore by viewModel.uiState.collectPartialAsState(
        prop1 = NotificationsListUiState::hasMore,
        initial = true
    )
    val data by viewModel.uiState.collectPartialAsState(
        prop1 = NotificationsListUiState::data,
        initial = persistentListOf()
    )
    val currentPage by viewModel.uiState.collectPartialAsState(
        prop1 = NotificationsListUiState::currentPage,
        initial = 1
    )
    val pullRefreshState = rememberPullRefreshState(
        refreshing = isRefreshing,
        onRefresh = { viewModel.send(NotificationsListUiIntent.Refresh) }
    )

    val lazyListState = rememberSaveable(saver = LazyListState.Saver) { LazyListState() }
    Box(
        modifier = Modifier.pullRefresh(pullRefreshState)
    ) {
        LoadMoreLayout(
            isLoading = isLoadingMore,
            onLoadMore = { viewModel.send(NotificationsListUiIntent.LoadMore(currentPage + 1)) },
            loadEnd = !hasMore,
            lazyListState = lazyListState,
        ) {
            MyLazyColumn(
                contentPadding = PaddingValues(vertical = 4.dp),
                state = lazyListState,
            ) {
                items(
                    items = data,
                    key = { it.itemKey },
                ) { item ->
                    val info = item.info
                    val blocked = item.blocked
                    Container {
                        BlockableContent(
                            blocked = blocked,
                            blockedTip = {
                                BlockTip {
                                    Text(
                                        text = stringResource(id = R.string.tip_blocked_message)
                                    )
                                }
                            },
                            modifier = Modifier
                                .padding(horizontal = 16.dp, vertical = 12.dp)
                        ) {
                            Column(
                                modifier = Modifier
                                    .debounceClickable(onClick = {
                                        openMessageTarget(navigator, info)
                                    })
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                if (info.replyer != null) {
                                    UserHeader(
                                        avatar = {
                                            Avatar(
                                                data = StringUtil.getAvatarUrl(info.replyer.portrait),
                                                size = Sizes.Small,
                                                contentDescription = null
                                            )
                                        },
                                        name = {
                                            Text(
                                                text = info.replyer.nameShow ?: info.replyer.name
                                                ?: ""
                                            )
                                        },
                                        onClick = {
                                            info.replyer.id?.toLongOrNull()?.takeIf { it != 0L }?.let { uid ->
                                                navigator.navigate(UserProfilePageDestination(uid))
                                            }
                                        },
                                        desc = {
                                            Text(
                                                text = info.time?.let {
                                                    DateTimeUtils.getRelativeTimeString(
                                                        LocalContext.current,
                                                        it
                                                    )
                                                } ?: ""
                                            )
                                        },
                                    ) {}
                                }
                                EmoticonText(text = info.content ?: "")
                                val quoteText = when (type) {
                                    NotificationsType.ReplyMe -> {
                                        if ("1" == info.isFloor) {
                                            info.quoteContent
                                        } else {
                                            stringResource(
                                                id = R.string.text_message_list_item_reply_my_thread,
                                                info.title ?: ""
                                            )
                                        }
                                    }

                                    NotificationsType.LikeMe, NotificationsType.AtMe -> {
                                        val cleanTitle = info.title?.trim().orEmpty()
                                        val cleanForum = info.forumName?.trim().orEmpty()
                                        when {
                                            cleanForum.isNotEmpty() && cleanTitle.isNotEmpty() -> "${cleanForum}吧 · $cleanTitle"
                                            cleanTitle.isNotEmpty() -> cleanTitle
                                            cleanForum.isNotEmpty() -> "${cleanForum}吧"
                                            else -> null
                                        }
                                    }
                                }
                                if (quoteText != null) {
                                    EmoticonText(
                                        text = quoteText,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(6.dp))
                                            .debounceClickable(onClick = {
                                                openMessageTarget(navigator, info)
                                            })
                                            .background(
                                                ExtendedTheme.colors.chip,
                                                RoundedCornerShape(6.dp)
                                            )
                                            .padding(8.dp),
                                        color = ExtendedTheme.colors.onChip,
                                        fontSize = 12.sp,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        PullRefreshIndicator(
            refreshing = isRefreshing,
            state = pullRefreshState,
            modifier = Modifier.align(Alignment.TopCenter),
            backgroundColor = ExtendedTheme.colors.pullRefreshIndicator,
            contentColor = ExtendedTheme.colors.primary,
        )
    }
}

private fun openMessageTarget(
    navigator: DestinationsNavigator,
    info: MessageListBean.MessageInfoBean,
) {
    val threadId = info.threadId?.toLongOrNull() ?: 0L
    if (threadId == 0L) return
    val postId = info.postId?.toLongOrNull() ?: 0L
    val quotePid = info.quotePid?.toLongOrNull() ?: 0L
    if (info.isFloor == "1" && postId != 0L) {
        navigator.navigate(
            SubPostsPageDestination(
                threadId = threadId,
                // 带上父楼层 pid，子楼页才能渲染出「该楼层 + 全部楼中楼」，
                // 否则只显示单条楼中楼、看不到上下文。
                postId = quotePid,
                subPostId = postId,
                loadFromSubPost = true
            )
        )
    } else {
        navigator.navigate(
            ThreadPageDestination(
                threadId = threadId,
                postId = postId,
                scrollToReply = postId != 0L
            )
        )
    }
}
