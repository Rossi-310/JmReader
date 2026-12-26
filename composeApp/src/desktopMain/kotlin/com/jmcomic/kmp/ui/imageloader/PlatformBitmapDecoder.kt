package com.jmcomic.kmp.ui.imageloader

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.ContentScale
import com.jmcomic.kmp.core.imaging.ImageFormatSniffer
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Canvas
import org.jetbrains.skia.Codec
import org.jetbrains.skia.Data
import org.jetbrains.skia.Image
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Rect
import kotlin.math.max
import kotlin.math.sqrt

private const val MAX_ANIM_MEMORY_BYTES = 48.0 * 1024.0 * 1024.0
private const val MAX_ANIM_FRAMES = 300

actual fun decodeMedia(bytes: ByteArray): DecodedMedia? {
    if (bytes.isEmpty()) return null
    if (!ImageFormatSniffer.isAnimatedCandidate(bytes)) {
        return decodeStaticFallback(bytes)
    }

    var data: Data? = null
    var codec: Codec? = null
    val rawFrames = mutableListOf<Bitmap>()
    try {
        data = Data.makeFromBytes(bytes)
        codec = Codec.makeFromData(data)
        val frameCount = codec.frameCount
        if (frameCount <= 1) {
            return decodeStaticFallback(bytes)
        }

        val srcWidth = codec.width
        val srcHeight = codec.height
        if (srcWidth <= 0 || srcHeight <= 0) {
            return decodeStaticFallback(bytes)
        }

        val clampedFrames = frameCount.coerceAtMost(MAX_ANIM_FRAMES)
        val estimatedTotal = clampedFrames.toDouble() * srcWidth.toDouble() * srcHeight.toDouble() * 4.0
        val scale = if (estimatedTotal > MAX_ANIM_MEMORY_BYTES) {
            sqrt(MAX_ANIM_MEMORY_BYTES / estimatedTotal).coerceIn(0.25, 1.0)
        } else {
            1.0
        }
        val outWidth = max(1, (srcWidth * scale).toInt())
        val outHeight = max(1, (srcHeight * scale).toInt())
        val needResize = outWidth != srcWidth || outHeight != srcHeight

        val resultFrames = ArrayList<AnimatedFrame>(clampedFrames)
        for (i in 0 until clampedFrames) {
            val info = codec.getFrameInfo(i)
            val req = info.requiredFrame
            val dst = Bitmap()
            dst.allocPixels(codec.imageInfo)
            if (req in 0 until i) {
                val basePixels = rawFrames[req].readPixels()
                if (basePixels != null) {
                    dst.installPixels(basePixels)
                }
                codec.readPixels(dst, i, req)
            } else {
                codec.readPixels(dst, i, -1)
            }
            rawFrames.add(dst)

            val composeBitmap = if (needResize) {
                val scaled = Bitmap()
                scaled.allocN32Pixels(outWidth, outHeight)
                val fullImg = Image.makeFromBitmap(dst)
                try {
                    Canvas(scaled).drawImageRect(
                        fullImg,
                        Rect.makeWH(srcWidth.toFloat(), srcHeight.toFloat()),
                        Rect.makeWH(outWidth.toFloat(), outHeight.toFloat()),
                        Paint().apply { isAntiAlias = true },
                    )
                    Image.makeFromBitmap(scaled).use { it.toComposeImageBitmap() }
                } finally {
                    fullImg.close()
                    scaled.close()
                }
            } else {
                Image.makeFromBitmap(dst).use { it.toComposeImageBitmap() }
            }

            val durationMs = info.duration.let { if (it <= 10) 100 else it }
            resultFrames.add(AnimatedFrame(bitmap = composeBitmap, durationMs = durationMs))
        }

        return if (resultFrames.size > 1) {
            DecodedMedia.FrameSequence(frames = resultFrames, width = outWidth, height = outHeight)
        } else {
            resultFrames.firstOrNull()?.let { DecodedMedia.Static(it.bitmap) } ?: decodeStaticFallback(bytes)
        }
    } catch (_: Exception) {
        return decodeStaticFallback(bytes)
    } finally {
        rawFrames.forEach { runCatching { it.close() } }
        runCatching { codec?.close() }
        runCatching { data?.close() }
    }
}

private fun decodeStaticFallback(bytes: ByteArray): DecodedMedia? = runCatching {
    Image.makeFromEncoded(bytes).use { skiaImg ->
        DecodedMedia.Static(skiaImg.toComposeImageBitmap())
    }
}.getOrNull()

@Composable
actual fun PlatformAnimatedMediaView(
    media: DecodedMedia.PlatformAnimated,
    contentDescription: String?,
    contentScale: ContentScale,
    modifier: Modifier,
) {
    // Windows 桌面端始终走 Skia Codec -> DecodedMedia.FrameSequence，此处无需实现
}
