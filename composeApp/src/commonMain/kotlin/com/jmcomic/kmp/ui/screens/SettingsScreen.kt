package com.jmcomic.kmp.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import com.jmcomic.kmp.ui.components.JmIcons
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.jmcomic.kmp.core.model.*
import com.jmcomic.kmp.core.storage.PlatformPaths
import com.jmcomic.kmp.ui.LocalAppContainer
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    onOpenAlbum: (String) -> Unit,
) {
    val container = LocalAppContainer.current
    val settings by container.settingsFlow.collectAsState()
    val cacheStats by container.diskCache.statsFlow.collectAsState()
    val api = container.apiClient
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(Unit) {
        container.refreshCacheStats()
    }

    var sliderCacheMb by remember(settings.maxCacheSizeMb) {
        mutableStateOf(settings.maxCacheSizeMb.coerceIn(256, 4096).toFloat())
    }

    val apiDomains by api.domainManager.apiDomains.collectAsState()
    val imgDomains by api.domainManager.imageDomains.collectAsState()

    var showLoginDialog by remember { mutableStateOf(false) }
    var activeSubView by remember { mutableStateOf(0) } // 0 = 总览设置, 1 = 我的收藏, 2 = 观看历史, 3 = 我的追更

    var proxyMode by remember { mutableStateOf(settings.proxy.mode) }
    var proxyHost by remember { mutableStateOf(settings.proxy.host) }
    var proxyPortText by remember { mutableStateOf(settings.proxy.port.toString()) }
    var customDomainInput by remember { mutableStateOf("") }

    fun buildValidProxyConfig(
        mode: ProxyMode,
        host: String,
        portText: String,
        fallback: ProxyConfig,
    ): ProxyConfig? {
        return when (mode) {
            ProxyMode.NONE, ProxyMode.SYSTEM -> ProxyConfig(
                mode = mode,
                host = host.trim().ifBlank { fallback.host },
                port = portText.toIntOrNull()?.takeIf { it in 1..65535 } ?: fallback.port,
            )
            ProxyMode.HTTP, ProxyMode.SOCKS5 -> {
                val trimmedHost = host.trim()
                val port = portText.toIntOrNull()
                if (trimmedHost.isNotBlank() && port != null && port in 1..65535) {
                    ProxyConfig(mode = mode, host = trimmedHost, port = port)
                } else {
                    null
                }
            }
        }
    }

    fun commitProxy(
        mode: ProxyMode,
        host: String,
        portText: String,
        showFeedback: Boolean = false,
    ): Boolean {
        val currentSaved = container.settingsFlow.value.proxy
        val candidate = buildValidProxyConfig(mode, host, portText, currentSaved)
        if (candidate == null) {
            if (showFeedback) {
                scope.launch { snackbarHostState.showSnackbar("请输入有效的主机地址和端口 (1-65535)") }
            }
            return false
        }
        if (candidate != currentSaved) {
            container.updateSettings { it.copy(proxy = candidate) }
        }
        if (showFeedback) {
            val msg = when (candidate.mode) {
                ProxyMode.NONE -> "已切换为直连"
                ProxyMode.SYSTEM -> "已切换为跟随系统代理"
                ProxyMode.HTTP, ProxyMode.SOCKS5 -> "代理已生效：${candidate.mode.label} ${candidate.host}:${candidate.port}"
            }
            scope.launch { snackbarHostState.showSnackbar(msg) }
        }
        return true
    }

    LaunchedEffect(proxyMode, proxyHost, proxyPortText) {
        delay(350)
        commitProxy(proxyMode, proxyHost, proxyPortText, showFeedback = false)
    }

    val latestProxyMode by rememberUpdatedState(proxyMode)
    val latestProxyHost by rememberUpdatedState(proxyHost)
    val latestProxyPortText by rememberUpdatedState(proxyPortText)
    DisposableEffect(Unit) {
        onDispose {
            commitProxy(latestProxyMode, latestProxyHost, latestProxyPortText, showFeedback = false)
        }
    }

    var apiPings by remember { mutableStateOf<Map<String, DomainPingResult>>(emptyMap()) }
    var imgPings by remember { mutableStateOf<Map<String, DomainPingResult>>(emptyMap()) }
    var pinging by remember { mutableStateOf(false) }

    var favItems by remember { mutableStateOf<List<AlbumSummary>>(emptyList()) }
    var favFolders by remember { mutableStateOf<List<FavoriteFolder>>(emptyList()) }
    var selectedFolderId by remember { mutableStateOf("0") }
    var watchItems by remember { mutableStateOf<List<AlbumSummary>>(emptyList()) }
    var trackingItems by remember { mutableStateOf<List<AlbumSummary>>(emptyList()) }
    var loadingList by remember { mutableStateOf(false) }

    fun loadFavorites(folderId: String = selectedFolderId) {
        scope.launch {
            loadingList = true
            try {
                val res = api.getFavorites(page = 1, folderId = folderId)
                favItems = res.items
                favFolders = res.folders
            } catch (e: Exception) {
                snackbarHostState.showSnackbar(e.message ?: "获取收藏夹失败，请先登录")
            } finally {
                loadingList = false
            }
        }
    }

    fun loadWatchList() {
        scope.launch {
            loadingList = true
            try {
                watchItems = api.getWatchList(1).items
            } catch (e: Exception) {
                snackbarHostState.showSnackbar(e.message ?: "获取观看历史失败，请先登录")
            } finally {
                loadingList = false
            }
        }
    }

    fun loadTracking() {
        scope.launch {
            loadingList = true
            try {
                trackingItems = api.getTrackingList(1).items
            } catch (e: Exception) {
                snackbarHostState.showSnackbar(e.message ?: "获取追更列表失败，请先登录")
            } finally {
                loadingList = false
            }
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("账号与设置", style = MaterialTheme.typography.headlineSmall)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(
                        if (settings.darkTheme) JmIcons.DarkMode else JmIcons.LightMode,
                        contentDescription = null,
                    )
                    Switch(
                        checked = settings.darkTheme,
                        onCheckedChange = { dark -> container.updateSettings { it.copy(darkTheme = dark) } },
                    )
                }
            }

            TabRow(selectedTabIndex = activeSubView) {
                Tab(selected = activeSubView == 0, onClick = { activeSubView = 0 }, text = { Text("设置与网络") })
                Tab(
                    selected = activeSubView == 1,
                    onClick = { activeSubView = 1; loadFavorites() },
                    text = { Text("云端收藏") },
                )
                Tab(
                    selected = activeSubView == 2,
                    onClick = { activeSubView = 2; loadWatchList() },
                    text = { Text("观看历史") },
                )
                Tab(
                    selected = activeSubView == 3,
                    onClick = { activeSubView = 3; loadTracking() },
                    text = { Text("我的追更") },
                )
            }

            when (activeSubView) {
                0 -> {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        // 1. 账号卡片
                        item {
                            SectionCard(title = "禁漫账号") {
                                val profile = settings.savedUserProfile
                                if (api.isLoggedIn() && profile != null) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                    ) {
                                        Column {
                                            Text(profile.username, style = MaterialTheme.typography.titleMedium)
                                            Text(
                                                "UID: ${profile.uid} · Lv.${profile.level} ${profile.levelName} · JCoin: ${profile.coin}",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            FilledTonalButton(onClick = {
                                                scope.launch {
                                                    try {
                                                        val res = api.dailyCheckin()
                                                        snackbarHostState.showSnackbar(res.message)
                                                    } catch (e: Exception) {
                                                        snackbarHostState.showSnackbar(e.message ?: "签到失败")
                                                    }
                                                }
                                            }) { Text("每日签到") }
                                            OutlinedButton(onClick = {
                                                api.clearSession()
                                                container.updateSettings {
                                                    it.copy(
                                                        savedUsername = "",
                                                        savedPassword = "",
                                                        savedUserProfile = null,
                                                    )
                                                }
                                                scope.launch { snackbarHostState.showSnackbar("已退出登录") }
                                            }) { Text("退出") }
                                        }
                                    }
                                } else {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                    ) {
                                        Text(
                                            "未登录（不影响搜索、浏览和下载；登录后可同步收藏夹、评论与签到）",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.weight(1f),
                                        )
                                        Spacer(Modifier.width(12.dp))
                                        Button(onClick = { showLoginDialog = true }) { Text("登录账号") }
                                    }
                                }
                            }
                        }

                        // 2. 下载与导出设置
                        item {
                            SectionCard(title = "下载与导出") {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("当前下载目录", style = MaterialTheme.typography.titleSmall)
                                        Text(
                                            settings.downloadRootPath,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        OutlinedButton(onClick = {
                                            PlatformPaths.openFolder(File(settings.downloadRootPath))
                                        }) { Text("打开") }
                                        FilledTonalButton(onClick = {
                                            val picked = PlatformPaths.pickDownloadDirectory(settings.downloadRootPath)
                                            if (!picked.isNullOrBlank()) {
                                                container.updateSettings { it.copy(downloadRootPath = picked) }
                                            } else {
                                                scope.launch { snackbarHostState.showSnackbar("当前平台默认保存到应用私有目录（已隐藏，不出现在相册与最近文件）") }
                                            }
                                        }) { Text("更改") }
                                    }
                                }

                                HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))

                                SettingToggleRow(
                                    title = "生成 ComicInfo.xml 元数据",
                                    subtitle = "兼容 Komga / Kavita / Mihon 等漫画管理器",
                                    checked = settings.exportComicInfoXml,
                                    onCheckedChange = { v -> container.updateSettings { it.copy(exportComicInfoXml = v) } },
                                )
                                SettingToggleRow(
                                    title = "同时打包 CBZ 归档文件",
                                    subtitle = "与下载图片保存在同一目录",
                                    checked = settings.exportCbzArchive,
                                    onCheckedChange = { v -> container.updateSettings { it.copy(exportCbzArchive = v) } },
                                )

                                HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))

                                Text("章节并发数：${settings.chapterConcurrency}", style = MaterialTheme.typography.labelMedium)
                                Slider(
                                    value = settings.chapterConcurrency.toFloat(),
                                    onValueChange = { v -> container.updateSettings { it.copy(chapterConcurrency = v.toInt().coerceIn(1, 4)) } },
                                    valueRange = 1f..4f,
                                    steps = 2,
                                )

                                Text("图片并发数：${settings.imageConcurrency}", style = MaterialTheme.typography.labelMedium)
                                Slider(
                                    value = settings.imageConcurrency.toFloat(),
                                    onValueChange = { v -> container.updateSettings { it.copy(imageConcurrency = v.toInt().coerceIn(1, 12)) } },
                                    valueRange = 1f..12f,
                                    steps = 10,
                                )
                            }
                        }

                        // 3. 代理与防失联域名测速
                        item {
                            SectionCard(title = "网络代理与域名测速") {
                                val activeProxyText = when (settings.proxy.mode) {
                                    ProxyMode.NONE -> "当前生效：直连（绕过系统代理）"
                                    ProxyMode.SYSTEM -> "当前生效：跟随系统代理"
                                    ProxyMode.HTTP -> "当前生效：HTTP ${settings.proxy.host}:${settings.proxy.port}"
                                    ProxyMode.SOCKS5 -> "当前生效：SOCKS5 ${settings.proxy.host}:${settings.proxy.port}"
                                }
                                Text(
                                    activeProxyText,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                                Row(
                                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    ProxyMode.entries.forEach { m ->
                                        FilterChip(
                                            selected = proxyMode == m,
                                            onClick = {
                                                proxyMode = m
                                                commitProxy(m, proxyHost, proxyPortText, showFeedback = false)
                                            },
                                            label = { Text(m.label) },
                                        )
                                    }
                                    AssistChip(
                                        onClick = {
                                            proxyMode = ProxyMode.HTTP
                                            proxyHost = "127.0.0.1"
                                            proxyPortText = "7890"
                                            commitProxy(ProxyMode.HTTP, "127.0.0.1", "7890", showFeedback = true)
                                        },
                                        label = { Text("Clash 预设 7890") },
                                    )
                                }
                                if (proxyMode == ProxyMode.HTTP || proxyMode == ProxyMode.SOCKS5) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        OutlinedTextField(
                                            value = proxyHost,
                                            onValueChange = { proxyHost = it },
                                            label = { Text("主机") },
                                            singleLine = true,
                                            modifier = Modifier.weight(2f),
                                        )
                                        OutlinedTextField(
                                            value = proxyPortText,
                                            onValueChange = { proxyPortText = it.filter(Char::isDigit) },
                                            label = { Text("端口") },
                                            singleLine = true,
                                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                            modifier = Modifier.weight(1f),
                                        )
                                    }
                                    if (buildValidProxyConfig(proxyMode, proxyHost, proxyPortText, settings.proxy) == null) {
                                        Text(
                                            "主机或端口 (1-65535) 无效，当前仍使用上一生效配置",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.error,
                                        )
                                    }
                                }
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Button(onClick = {
                                        commitProxy(proxyMode, proxyHost, proxyPortText, showFeedback = true)
                                    }) { Text("应用并保存") }

                                    FilledTonalButton(onClick = {
                                        scope.launch {
                                            val updated = api.refreshApiDomainsFromServers()
                                            snackbarHostState.showSnackbar("已更新 API 域名列表 (${updated.size} 个)")
                                        }
                                    }) { Text("拉取最新域名") }

                                    OutlinedButton(
                                        enabled = !pinging,
                                        onClick = {
                                            scope.launch {
                                                pinging = true
                                                try {
                                                    apiPings = api.pingAllApiDomains().associateBy { it.domain }
                                                    imgPings = api.pingAllImageDomains().associateBy { it.domain }
                                                } finally {
                                                    pinging = false
                                                }
                                            }
                                        },
                                    ) { Text(if (pinging) "测速中..." else "全节点测速") }
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    OutlinedTextField(
                                        value = customDomainInput,
                                        onValueChange = { customDomainInput = it },
                                        placeholder = { Text("手动添加 API 域名并置顶") },
                                        singleLine = true,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Button(
                                        enabled = customDomainInput.isNotBlank(),
                                        onClick = {
                                            val d = customDomainInput.trim()
                                            api.domainManager.prependApiDomain(d)
                                            container.updateSettings {
                                                it.copy(customApiDomains = (listOf(d) + it.customApiDomains).distinct())
                                            }
                                            customDomainInput = ""
                                        },
                                    ) { Text("置顶") }
                                }

                                Text("API 域名节点（点击置顶优先使用）：", style = MaterialTheme.typography.labelMedium)
                                apiDomains.forEach { d ->
                                    val ping = apiPings[d]
                                    val label = when {
                                        ping == null -> "未测速"
                                        ping.ok -> "${ping.latencyMs} ms"
                                        else -> "失败 (${ping.error})"
                                    }
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(d, style = MaterialTheme.typography.bodySmall)
                                        TextButton(onClick = { api.domainManager.prependApiDomain(d) }) {
                                            Text(
                                                label,
                                                color = if (ping?.ok == true) MaterialTheme.colorScheme.primary
                                                else MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                    }
                                }

                                HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                                Text("图床 CDN 节点：", style = MaterialTheme.typography.labelMedium)
                                imgDomains.take(6).forEach { d ->
                                    val ping = imgPings[d]
                                    val label = when {
                                        ping == null -> "未测速"
                                        ping.ok -> "${ping.latencyMs} ms"
                                        else -> "不可达"
                                    }
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(d, style = MaterialTheme.typography.bodySmall)
                                        TextButton(onClick = { api.domainManager.prependImageDomain(d) }) {
                                            Text(label)
                                        }
                                    }
                                }
                            }
                        }

                        // 4. 缓存管理
                        item {
                            SectionCard(title = "缓存管理") {
                                val maxBytes = (settings.maxCacheSizeMb.toLong().coerceAtLeast(64L)) * 1024L * 1024L
                                val ratio = (cacheStats.totalBytes.toDouble() / maxBytes.toDouble()).toFloat().coerceIn(0f, 1f)
                                Text(
                                    "已用 ${formatByteSize(cacheStats.totalBytes)} / ${formatCacheMb(settings.maxCacheSizeMb)}",
                                    style = MaterialTheme.typography.titleSmall,
                                )
                                Text(
                                    "页面与本子缓存 ${formatByteSize(cacheStats.apiBytes)} (${cacheStats.apiEntryCount} 项) · 图片缓存 ${formatByteSize(cacheStats.imageBytes)} (${cacheStats.imageEntryCount} 张)",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                LinearProgressIndicator(
                                    progress = { ratio },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                Text(
                                    "缓存上限：${formatCacheMb(sliderCacheMb.toInt())}（超出上限时按 LRU 自动淘汰最久未访问的内容）",
                                    style = MaterialTheme.typography.labelMedium,
                                )
                                val presets = listOf(
                                    256 to "256 MB",
                                    512 to "512 MB",
                                    1024 to "1 GB",
                                    2048 to "2 GB",
                                    4096 to "4 GB",
                                )
                                Row(
                                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    presets.forEach { (mb, label) ->
                                        FilterChip(
                                            selected = settings.maxCacheSizeMb == mb,
                                            onClick = {
                                                sliderCacheMb = mb.toFloat()
                                                container.updateSettings { it.copy(maxCacheSizeMb = mb) }
                                                scope.launch { snackbarHostState.showSnackbar("缓存上限已设为 $label") }
                                            },
                                            label = { Text(label) },
                                        )
                                    }
                                }
                                Slider(
                                    value = sliderCacheMb,
                                    onValueChange = { raw ->
                                        val snapped = ((raw / 256f).toInt().coerceIn(1, 16) * 256).toFloat()
                                        sliderCacheMb = snapped
                                    },
                                    onValueChangeFinished = {
                                        val mb = ((sliderCacheMb / 256f).toInt().coerceIn(1, 16) * 256)
                                        container.updateSettings { it.copy(maxCacheSizeMb = mb) }
                                    },
                                    valueRange = 256f..4096f,
                                    steps = 14,
                                )
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Button(onClick = {
                                        container.clearAllCache {
                                            scope.launch { snackbarHostState.showSnackbar("已清理全部缓存") }
                                        }
                                    }) { Text("清理全部缓存") }
                                    FilledTonalButton(onClick = {
                                        container.clearApiCache {
                                            scope.launch { snackbarHostState.showSnackbar("已清理页面与本子缓存") }
                                        }
                                    }) { Text("仅清理页面缓存") }
                                    OutlinedButton(onClick = {
                                        container.refreshCacheStats()
                                    }) { Text("刷新统计") }
                                }
                            }
                        }

                        // 5. 关于
                        item {
                            SectionCard(title = "关于") {
                                Text(
                                    "JMComic KMP v1.2.1 · 移动端 API 协议 · Windows 11 & Android 15",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
                1 -> {
                    Column(modifier = Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (favFolders.isNotEmpty()) {
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                FilterChip(
                                    selected = selectedFolderId == "0",
                                    onClick = { selectedFolderId = "0"; loadFavorites("0") },
                                    label = { Text("全部") },
                                )
                                favFolders.forEach { f ->
                                    FilterChip(
                                        selected = selectedFolderId == f.fid,
                                        onClick = { selectedFolderId = f.fid; loadFavorites(f.fid) },
                                        label = { Text(f.name) },
                                    )
                                }
                            }
                        }
                        SimpleAlbumList(items = favItems, loading = loadingList, onOpenAlbum = onOpenAlbum)
                    }
                }
                2 -> {
                    Box(modifier = Modifier.fillMaxSize().padding(16.dp)) {
                        SimpleAlbumList(items = watchItems, loading = loadingList, onOpenAlbum = onOpenAlbum)
                    }
                }
                3 -> {
                    Box(modifier = Modifier.fillMaxSize().padding(16.dp)) {
                        SimpleAlbumList(items = trackingItems, loading = loadingList, onOpenAlbum = onOpenAlbum)
                    }
                }
            }
        }
    }

    if (showLoginDialog) {
        var username by remember { mutableStateOf(settings.savedUsername) }
        var password by remember { mutableStateOf("") }
        var loggingIn by remember { mutableStateOf(false) }
        var loginError by remember { mutableStateOf<String?>(null) }

        AlertDialog(
            onDismissRequest = { if (!loggingIn) showLoginDialog = false },
            title = { Text("登录禁漫账号") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = username,
                        onValueChange = { username = it },
                        label = { Text("用户名") },
                        singleLine = true,
                    )
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = { Text("密码") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                    )
                    if (loginError != null) {
                        Text(loginError!!, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = !loggingIn && username.isNotBlank() && password.isNotBlank(),
                    onClick = {
                        scope.launch {
                            loggingIn = true
                            loginError = null
                            try {
                                val profile = api.login(username.trim(), password)
                                container.updateSettings {
                                    it.copy(
                                        savedUsername = username.trim(),
                                        savedPassword = password,
                                        savedUserProfile = profile,
                                    )
                                }
                                showLoginDialog = false
                                snackbarHostState.showSnackbar("欢迎回来，${profile.username}")
                            } catch (e: Exception) {
                                loginError = e.message ?: "登录失败"
                            } finally {
                                loggingIn = false
                            }
                        }
                    },
                ) { Text(if (loggingIn) "登录中..." else "登录") }
            },
            dismissButton = {
                TextButton(enabled = !loggingIn, onClick = { showLoginDialog = false }) { Text("取消") }
            },
        )
    }
}

@Composable
private fun SectionCard(
    title: String,
    content: @Composable ColumnScope.() -> Unit,
) {
    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}

@Composable
private fun SettingToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun SimpleAlbumList(
    items: List<AlbumSummary>,
    loading: Boolean,
    onOpenAlbum: (String) -> Unit,
) {
    when {
        loading && items.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
        items.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("暂无数据（请先登录账号）", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        else -> LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(items, key = { it.id }) { item ->
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surface,
                    onClick = { onOpenAlbum(item.id) },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(item.name, style = MaterialTheme.typography.titleSmall, maxLines = 1)
                            Text("JM${item.id} · ${item.author}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Icon(JmIcons.ChevronRight, contentDescription = null)
                    }
                }
            }
        }
    }
}

private fun formatByteSize(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return String.format("%.1f KB", kb)
    val mb = kb / 1024.0
    if (mb < 1024.0) return String.format("%.1f MB", mb)
    val gb = mb / 1024.0
    return String.format("%.2f GB", gb)
}

private fun formatCacheMb(mb: Int): String =
    if (mb % 1024 == 0) "${mb / 1024} GB" else "$mb MB"
