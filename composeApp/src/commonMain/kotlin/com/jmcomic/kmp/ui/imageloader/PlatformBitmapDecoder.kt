package com.jmcomic.kmp.ui.imageloader

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale

data class AnimatedFrame(
    val bitmap: ImageBitmap,
    val durationMs: Int,
)

sealed class DecodedMedia {
    abstract val width: Int
    abstract val height: Int
    abstract val estimatedMemoryBytes: Long

    data class Static(val bitmap: ImageBitmap) : DecodedMedia() {
        override val width: Int get() = bitmap.width
        override val height: Int get() = bitmap.height
        override val estimatedMemoryBytes: Long
            get() = bitmap.width.toLong() * bitmap.height.toLong() * 4L
    }

    data class FrameSequence(
        val frames: List<AnimatedFrame>,
        override val width: Int,
        override val height: Int,
    ) : DecodedMedia() {
        override val estimatedMemoryBytes: Long
            get() = frames.sumOf { it.bitmap.width.toLong() * it.bitmap.height.toLong() * 4L }
    }

    data class PlatformAnimated(
        val rawBytes: ByteArray,
        override val width: Int,
        override val height: Int,
    ) : DecodedMedia() {
        override val estimatedMemoryBytes: Long
            get() = rawBytes.size.toLong() + width.toLong() * height.toLong() * 4L

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is PlatformAnimated) return false
            return width == other.width && height == other.height && rawBytes.contentEquals(other.rawBytes)
        }

        override fun hashCode(): Int {
            var result = rawBytes.contentHashCode()
            result = 31 * result + width
            result = 31 * result + height
            return result
        }
    }
}

expect fun decodeMedia(bytes: ByteArray): DecodedMedia?

@Composable
expect fun PlatformAnimatedMediaView(
    media: DecodedMedia.PlatformAnimated,
    contentDescription: String?,
    contentScale: ContentScale,
    modifier: Modifier,
)
