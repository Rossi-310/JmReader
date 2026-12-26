package com.jmcomic.kmp.core.imaging

import com.jmcomic.kmp.core.model.JmException
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Canvas
import org.jetbrains.skia.Color
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Rect

actual object PlatformImageCodec {
    actual fun detectImageExtension(bytes: ByteArray): String = ImageFormatSniffer.detectExtension(bytes)

    actual fun descrambleImageBytes(
        encoded: ByteArray,
        sliceNum: Int,
        targetExtension: String?,
        quality: Int,
    ): ByteArray {
        val srcExt = detectImageExtension(encoded)
        val normalizedTarget = targetExtension?.lowercase()?.let { if (it.startsWith(".")) it else ".$it" }
        if (sliceNum <= 1 && (normalizedTarget == null || normalizedTarget == srcExt)) {
            return encoded
        }
        if (srcExt == ".gif" && (normalizedTarget == null || normalizedTarget == ".gif")) {
            return encoded
        }

        val srcImage = Image.makeFromEncoded(encoded)
        val width = srcImage.width
        val height = srcImage.height
        val outputBitmap = Bitmap()
        var outImage: Image? = null
        try {
            outputBitmap.allocN32Pixels(width, height)
            val canvas = Canvas(outputBitmap)
            canvas.clear(Color.WHITE)
            val paint = Paint().apply { isAntiAlias = false }
            if (sliceNum <= 1) {
                canvas.drawImage(srcImage, 0f, 0f, paint)
            } else {
                val slices = JmScrambleTool.computeSlices(height, sliceNum)
                for (slice in slices) {
                    val srcRect = Rect.makeXYWH(
                        0f,
                        slice.ySrc.toFloat(),
                        width.toFloat(),
                        slice.sliceHeight.toFloat(),
                    )
                    val dstRect = Rect.makeXYWH(
                        0f,
                        slice.yDst.toFloat(),
                        width.toFloat(),
                        slice.sliceHeight.toFloat(),
                    )
                    canvas.drawImageRect(srcImage, srcRect, dstRect, paint)
                }
            }
            outImage = Image.makeFromBitmap(outputBitmap)
            val safeQuality = quality.coerceIn(50, 100)
            val requestedFmt = when (normalizedTarget ?: srcExt) {
                ".jpg", ".jpeg" -> EncodedImageFormat.JPEG
                ".png" -> EncodedImageFormat.PNG
                ".webp" -> EncodedImageFormat.WEBP
                else -> EncodedImageFormat.WEBP
            }
            // WebP 硬限制最大边长为 16383 px；超长条漫自动回退为 JPEG
            val fmt = if (requestedFmt == EncodedImageFormat.WEBP && (width > 16000 || height > 16000)) {
                EncodedImageFormat.JPEG
            } else {
                requestedFmt
            }
            val data = outImage.encodeToData(fmt, safeQuality)
                ?: (if (fmt == EncodedImageFormat.WEBP) outImage.encodeToData(EncodedImageFormat.JPEG, safeQuality) else null)
                ?: outImage.encodeToData(EncodedImageFormat.PNG, safeQuality)
                ?: throw JmException("Skia 图片编码失败: fmt=$fmt (${width}x${height})")
            try {
                return data.bytes
            } finally {
                data.close()
            }
        } finally {
            outImage?.close()
            outputBitmap.close()
            srcImage.close()
        }
    }
}
