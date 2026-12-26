package com.jmcomic.kmp.ui.imageloader

import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.widget.ImageView
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.viewinterop.AndroidView
import com.jmcomic.kmp.core.imaging.ImageFormatSniffer
import java.nio.ByteBuffer

actual fun decodeMedia(bytes: ByteArray): DecodedMedia? {
    if (bytes.isEmpty()) return null
    if (ImageFormatSniffer.isAnimatedCandidate(bytes)) {
        val animated = runCatching {
            val source = ImageDecoder.createSource(ByteBuffer.wrap(bytes))
            val drawable = ImageDecoder.decodeDrawable(source)
            if (drawable is AnimatedImageDrawable && drawable.intrinsicWidth > 0 && drawable.intrinsicHeight > 0) {
                DecodedMedia.PlatformAnimated(
                    rawBytes = bytes,
                    width = drawable.intrinsicWidth,
                    height = drawable.intrinsicHeight,
                )
            } else {
                null
            }
        }.getOrNull()
        if (animated != null) return animated
    }
    return runCatching {
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()?.let {
            DecodedMedia.Static(it)
        }
    }.getOrNull()
}

@Composable
actual fun PlatformAnimatedMediaView(
    media: DecodedMedia.PlatformAnimated,
    contentDescription: String?,
    contentScale: ContentScale,
    modifier: Modifier,
) {
    val scaleType = when (contentScale) {
        ContentScale.Crop -> ImageView.ScaleType.CENTER_CROP
        ContentScale.Fit -> ImageView.ScaleType.FIT_CENTER
        ContentScale.FillWidth, ContentScale.FillBounds -> ImageView.ScaleType.FIT_XY
        ContentScale.Inside -> ImageView.ScaleType.CENTER_INSIDE
        else -> ImageView.ScaleType.FIT_CENTER
    }

    AndroidView(
        modifier = modifier,
        factory = { context ->
            ImageView(context).apply {
                // 不拦截触摸事件，保证 Compose 的滑动、单击、双击和双指捏合手势完全正常
                isClickable = false
                isFocusable = false
                isLongClickable = false
                adjustViewBounds = false
                this.scaleType = scaleType
                this.contentDescription = contentDescription
            }
        },
        update = { imageView ->
            imageView.scaleType = scaleType
            imageView.contentDescription = contentDescription
            if (imageView.tag !== media) {
                (imageView.drawable as? AnimatedImageDrawable)?.stop()
                val loaded = runCatching {
                    val source = ImageDecoder.createSource(ByteBuffer.wrap(media.rawBytes))
                    ImageDecoder.decodeDrawable(source)
                }.getOrNull()
                if (loaded is AnimatedImageDrawable) {
                    loaded.repeatCount = AnimatedImageDrawable.REPEAT_INFINITE
                    imageView.setImageDrawable(loaded)
                    loaded.start()
                } else if (loaded != null) {
                    imageView.setImageDrawable(loaded)
                } else {
                    val fallback = runCatching {
                        BitmapFactory.decodeByteArray(media.rawBytes, 0, media.rawBytes.size)
                    }.getOrNull()
                    imageView.setImageBitmap(fallback)
                }
                imageView.tag = media
            }
        },
        onRelease = { imageView ->
            (imageView.drawable as? AnimatedImageDrawable)?.stop()
            imageView.setImageDrawable(null)
            imageView.tag = null
        },
    )
}
