package com.jmcomic.kmp.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import com.jmcomic.kmp.ui.components.JmIcons
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.jmcomic.kmp.core.model.*
import com.jmcomic.kmp.core.util.JmTextParser
import com.jmcomic.kmp.ui.LocalAppContainer
import com.jmcomic.kmp.ui.components.AlbumGridCard
import com.jmcomic.kmp.ui.components.EmptyStateBox
import com.jmcomic.kmp.ui.components.ErrorStateBox
import com.jmcomic.kmp.ui.state.DiscoverTab

@Composable
fun DiscoverScreen(
    externalSearchQuery: String?,
    onExternalSearchConsumed: () -> Unit,
    onOpenAlbum: (String) -> Unit,
) {
    val container = LocalAppContainer.current
    val state = container.discoverState

    val gridState = rememberLazyGridState(
        initialFirstVisibleItemIndex = state.savedScrollIndex,
        initialFirstVisibleItemScrollOffset = state.savedScrollOffset,
    )

    val detectedJmIds = remember(state.searchText) {
        if (state.searchText.isBlank()) emptyList() else JmTextParser.extractJmIdsFromMixedText(state.searchText)
    }

    LaunchedEffect(Unit) {
        state.ensureInitialLoaded()
    }

    LaunchedEffect(externalSearchQuery) {
        if (!externalSearchQuery.isNullOrBlank()) {
            state.applyExternalSearch(externalSearchQuery)
            onExternalSearchConsumed()
        }
    }

    // 实时记录滚动位置，切到其他页面再切回时原位恢复
    LaunchedEffect(gridState) {
        snapshotFlow {
            gridState.firstVisibleItemIndex to gridState.firstVisibleItemScrollOffset
        }.collect { (index, offset) ->
            state.updateScrollPosition(index, offset)
        }
    }

    var lastResetToken by remember { mutableStateOf(state.scrollResetToken) }
    LaunchedEffect(state.scrollResetToken) {
        if (state.scrollResetToken != lastResetToken) {
            lastResetToken = state.scrollResetToken
            gridState.scrollToItem(0, 0)
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // 顶部搜索栏 + JM 车号直达识别
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = state.searchText,
                onValueChange = { state.searchText = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("搜索关键词、标签，或粘贴 JM 车号 / 链接 / 混合文本...") },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                leadingIcon = { Icon(JmIcons.Search, contentDescription = null) },
                trailingIcon = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (state.searchText.isNotEmpty()) {
                            IconButton(onClick = { state.clearSearch() }) {
                                Icon(JmIcons.Clear, contentDescription = "清除")
                            }
                        }
                        IconButton(
                            enabled = !state.isLoading && !state.isRefreshing,
                            onClick = { state.refreshCurrentView() },
                        ) {
                            Icon(JmIcons.Refresh, contentDescription = "刷新")
                        }
                        FilledTonalIconButton(
                            onClick = { state.submitSearch(state.searchText) },
                            modifier = Modifier.padding(end = 6.dp),
                        ) {
                            Icon(JmIcons.ArrowForward, contentDescription = "搜索")
                        }
                    }
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = {
                    state.submitSearch(state.searchText)
                }),
            )

            // 车号智能识别横幅（类似原版 jmv 命令）
            if (detectedJmIds.isNotEmpty()) {
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                            .horizontalScroll(rememberScrollState()),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "检测到车号：",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                        detectedJmIds.take(4).forEach { id ->
                            Button(
                                onClick = { onOpenAlbum(id) },
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                            ) {
                                Text("直达 JM$id")
                            }
                        }
                    }
                }
            }

            // 热门标签快选
            if (state.hotTags.isNotEmpty() && state.activeSearchQuery.isEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    state.hotTags.forEach { tag ->
                        AssistChip(
                            onClick = { state.submitSearch(tag) },
                            label = { Text(tag, style = MaterialTheme.typography.labelMedium) },
                        )
                    }
                }
            }

            if (state.activeSearchQuery.isNotBlank()) {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FilterChip(
                        selected = true,
                        onClick = { state.clearSearch() },
                        label = { Text("关键词: ${state.activeSearchQuery} ×") },
                    )
                    listOf(
                        JmOrderBy.LATEST,
                        JmOrderBy.VIEW,
                        JmOrderBy.LIKE,
                        JmOrderBy.PICTURE,
                        JmOrderBy.OLD,
                    ).forEach { order ->
                        FilterChip(
                            selected = state.searchOrder == order,
                            onClick = { state.selectSearchOrder(order) },
                            label = { Text(order.label) },
                        )
                    }
                }
            } else {
                // 发现板块 Tab
                ScrollableTabRow(
                    selectedTabIndex = state.activeTab.ordinal,
                    edgePadding = 0.dp,
                    containerColor = MaterialTheme.colorScheme.background,
                ) {
                    DiscoverTab.entries.forEach { tab ->
                        Tab(
                            selected = state.activeTab == tab,
                            onClick = { state.selectTab(tab) },
                            text = { Text(tab.label) },
                        )
                    }
                }
            }
        }

        // 分类/每周必看/连载筛选条
        if (state.activeSearchQuery.isBlank()) {
            when (state.activeTab) {
                DiscoverTab.CATEGORY -> {
                    Column(
                        modifier = Modifier.padding(horizontal = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            JmCategory.entries.forEach { cat ->
                                FilterChip(
                                    selected = state.selectedCategory == cat,
                                    onClick = { state.selectCategory(cat) },
                                    label = { Text(cat.label) },
                                )
                            }
                        }
                        if (state.selectedCategory.subCategories.isNotEmpty()) {
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                FilterChip(
                                    selected = state.selectedSubCategory == null,
                                    onClick = { state.selectSubCategory(null) },
                                    label = { Text("全部子分类") },
                                )
                                state.selectedCategory.subCategories.forEach { sub ->
                                    FilterChip(
                                        selected = state.selectedSubCategory == sub.apiValue,
                                        onClick = { state.selectSubCategory(sub.apiValue) },
                                        label = { Text(sub.label) },
                                    )
                                }
                            }
                        }
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            listOf(JmOrderBy.VIEW, JmOrderBy.LATEST, JmOrderBy.LIKE, JmOrderBy.PICTURE).forEach { ord ->
                                FilterChip(
                                    selected = state.categoryOrder == ord,
                                    onClick = { state.selectCategoryOrder(ord) },
                                    label = { Text(ord.label) },
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            JmTimeRange.entries.forEach { tr ->
                                FilterChip(
                                    selected = state.categoryTime == tr,
                                    onClick = { state.selectCategoryTime(tr) },
                                    label = { Text(tr.label) },
                                )
                            }
                        }
                    }
                }
                DiscoverTab.WEEK -> {
                    state.weekMeta?.let { meta ->
                        Column(
                            modifier = Modifier.padding(horizontal = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                meta.categories.take(12).forEach { cat ->
                                    FilterChip(
                                        selected = state.selectedWeekCategoryId == cat.id,
                                        onClick = { state.selectWeekCategory(cat.id) },
                                        label = { Text(cat.title.ifBlank { "第${cat.id}期" }) },
                                    )
                                }
                            }
                            if (meta.types.isNotEmpty()) {
                                Row(
                                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    meta.types.forEach { t ->
                                        FilterChip(
                                            selected = state.selectedWeekType == t.id,
                                            onClick = { state.selectWeekType(t.id) },
                                            label = { Text(t.title) },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                DiscoverTab.SERIALIZATION -> {
                    Column(
                        modifier = Modifier.padding(horizontal = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            JmSerializationType.entries.forEach { t ->
                                FilterChip(
                                    selected = state.serType == t,
                                    onClick = { state.selectSerType(t) },
                                    label = { Text(t.label) },
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            val dayLabels = listOf(
                                "0" to "已完结",
                                "1" to "周一",
                                "2" to "周二",
                                "3" to "周三",
                                "4" to "周四",
                                "5" to "周五",
                                "6" to "周六",
                                "7" to "周日",
                            )
                            dayLabels.forEach { (code, label) ->
                                FilterChip(
                                    selected = state.serDate == code,
                                    onClick = { state.selectSerDate(code) },
                                    label = { Text(label) },
                                )
                            }
                        }
                    }
                }
                DiscoverTab.RANDOM -> {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        FilledTonalButton(onClick = { state.refreshCurrentView() }) {
                            Icon(JmIcons.Shuffle, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("换一批")
                        }
                    }
                }
                else -> Unit
            }
        }

        // 后台刷新细进度条（有缓存时无阻塞感）
        if (state.isRefreshing) {
            LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth().height(2.dp),
            )
        }

        // SWR 状态提示横幅（已更新 / 刷新失败保留缓存）
        state.statusBanner?.let { banner ->
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp)
                    .clickable {
                        if (banner.contains("失败")) state.refreshCurrentView() else state.dismissBanner()
                    },
                shape = RoundedCornerShape(8.dp),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = banner,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.weight(1f),
                    )
                    if (banner.contains("失败")) {
                        Text(
                            text = "重试",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(start = 8.dp),
                        )
                    }
                }
            }
        }

        // 内容网格区域
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            when {
                state.errorMsg != null && state.items.isEmpty() -> {
                    ErrorStateBox(
                        message = state.errorMsg.orEmpty(),
                        onRetry = { state.refreshCurrentView() },
                        modifier = Modifier.align(Alignment.Center),
                    )
                }
                state.isLoading && state.items.isEmpty() -> {
                    CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
                }
                state.items.isEmpty() -> {
                    EmptyStateBox(
                        title = "暂无内容",
                        subtitle = "请尝试更换关键词、切换分类或检查代理设置",
                        modifier = Modifier.align(Alignment.Center),
                    )
                }
                else -> {
                    LazyVerticalGrid(
                        state = gridState,
                        columns = GridCells.Adaptive(minSize = 152.dp),
                        contentPadding = PaddingValues(16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        items(state.items, key = { it.id }) { album ->
                            AlbumGridCard(
                                album = album,
                                onClick = { onOpenAlbum(album.id) },
                                badgeText = album.categoryTitle.takeIf { it.isNotBlank() },
                            )
                        }
                        if (state.hasMore) {
                            item(span = { GridItemSpan(maxLineSpan) }) {
                                Box(
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (state.isLoading) {
                                        CircularProgressIndicator(modifier = Modifier.size(28.dp))
                                    } else {
                                        OutlinedButton(onClick = {
                                            state.loadCurrentView(page = state.currentPage + 1, append = true)
                                        }) {
                                            Text("加载更多（第 ${state.currentPage + 1} 页）")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
