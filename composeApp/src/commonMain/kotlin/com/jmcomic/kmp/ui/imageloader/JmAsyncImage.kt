package com.jmcomic.kmp.ui.imageloader

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import com.jmcomic.kmp.ui.components.JmIcons
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import com.jmcomic.kmp.ui.LocalAppContainer
import kotlinx.coroutines.delay

@Composable
fun JmAsyncImage(
    request: JmImageRequest,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
    showProgress: Boolean = true,
    autoAspectRatio: Boolean = false,
    allowRetryOnClick: Boolean = false,
    pageLabel: String? = null,
) {
    val loader = LocalAppContainer.current.imageLoader
    var retryAttempt by remember(request.cacheKey) { mutableStateOf(0) }
    var media by remember(request.cacheKey) { mutableStateOf<DecodedMedia?>(loader.getCachedFromMemory(request.cacheKey)) }
    var failed by remember(request.cacheKey) { mutableStateOf(false) }

    LaunchedEffect(request.cacheKey, retryAttempt) {
        if (retryAttempt == 0 && media != null) return@LaunchedEffect
        failed = false
        val loaded = if (retryAttempt > 0) loader.reload(request) else loader.load(request)
        if (loaded != null) {
            media = loaded
        } else {
            failed = true
        }
    }

    val currentMedia = media
    val sizedModifier = when {
        autoAspectRatio && currentMedia != null && currentMedia.width > 0 && currentMedia.height > 0 ->
            modifier.aspectRatio(currentMedia.width.toFloat() / currentMedia.height.toFloat())
        autoAspectRatio ->
            modifier.heightIn(min = 320.dp)
        else ->
            modifier
    }

    Box(
        modifier = sizedModifier
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
            .then(
                if (failed && allowRetryOnClick) {
                    Modifier.clickable { retryAttempt++ }
                } else Modifier
            ),
        contentAlignment = Alignment.Center,
    ) {
        when (currentMedia) {
            is DecodedMedia.Static -> {
                Image(
                    bitmap = currentMedia.bitmap,
                    contentDescription = contentDescription,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = contentScale,
                )
            }
            is DecodedMedia.FrameSequence -> {
                var frameIndex by remember(currentMedia) { mutableStateOf(0) }
                LaunchedEffect(currentMedia) {
                    if (currentMedia.frames.size <= 1) return@LaunchedEffect
                    while (true) {
                        val safeIdx = frameIndex % currentMedia.frames.size
                        delay(currentMedia.frames[safeIdx].durationMs.coerceAtLeast(20).toLong())
                        frameIndex = (safeIdx + 1) % currentMedia.frames.size
                    }
                }
                val frame = currentMedia.frames[frameIndex % currentMedia.frames.size]
                Image(
                    bitmap = frame.bitmap,
                    contentDescription = contentDescription,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = contentScale,
                )
            }
            is DecodedMedia.PlatformAnimated -> {
                PlatformAnimatedMediaView(
                    media = currentMedia,
                    contentDescription = contentDescription,
                    contentScale = contentScale,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            null -> {
                when {
                    failed -> {
                        if (allowRetryOnClick) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.padding(16.dp),
                            ) {
                                Icon(
                                    imageVector = JmIcons.Refresh,
                                    contentDescription = "重试",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(28.dp),
                                )
                                Text(
                                    text = if (!pageLabel.isNullOrBlank()) "$pageLabel 加载失败，点击重试" else "加载失败，点击重试",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        } else {
                            Icon(
                                imageVector = JmIcons.BrokenImage,
                                contentDescription = contentDescription,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                                modifier = Modifier.size(28.dp),
                            )
                        }
                    }
                    showProgress -> {
                        CircularProgressIndicator(
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }
            }
        }
    }
}
