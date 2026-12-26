package com.jmcomic.kmp.core.imaging

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.os.Build
import com.jmcomic.kmp.core.model.JmException
import java.io.ByteArrayOutputStream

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

        val srcBitmap = BitmapFactory.decodeByteArray(encoded, 0, encoded.size)
            ?: throw JmException("Android Bitmap 解码失败")
        val width = srcBitmap.width
        val height = srcBitmap.height
        val dstBitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(dstBitmap)
            canvas.drawColor(Color.WHITE)
            if (sliceNum <= 1) {
                canvas.drawBitmap(srcBitmap, 0f, 0f, null)
            } else {
                val slices = JmScrambleTool.computeSlices(height, sliceNum)
                val srcRect = Rect()
                val dstRect = Rect()
                for (slice in slices) {
                    srcRect.set(0, slice.ySrc, width, slice.ySrc + slice.sliceHeight)
                    dstRect.set(0, slice.yDst, width, slice.yDst + slice.sliceHeight)
                    canvas.drawBitmap(srcBitmap, srcRect, dstRect, null)
                }
            }
            val safeQuality = quality.coerceIn(50, 100)
            val webpFmt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Bitmap.CompressFormat.WEBP_LOSSY
            } else {
                @Suppress("DEPRECATION")
                Bitmap.CompressFormat.WEBP
            }
            val requestedFmt = when (normalizedTarget ?: srcExt) {
                ".jpg", ".jpeg" -> Bitmap.CompressFormat.JPEG
                ".png" -> Bitmap.CompressFormat.PNG
                else -> webpFmt
            }
            // WebP 硬限制最大边长为 16383 px；超长条漫自动回退为 JPEG
            val compressFmt = if (requestedFmt == webpFmt && (width > 16000 || height > 16000)) {
                Bitmap.CompressFormat.JPEG
            } else {
                requestedFmt
            }
            val out = ByteArrayOutputStream(encoded.size.coerceAtLeast(16 * 1024))
            val encodedOk = dstBitmap.compress(compressFmt, safeQuality, out) || (
                compressFmt != Bitmap.CompressFormat.JPEG && run {
                    out.reset()
                    dstBitmap.compress(Bitmap.CompressFormat.JPEG, safeQuality, out)
                }
            )
            if (!encodedOk) {
                throw JmException("Android Bitmap 压缩失败: fmt=$compressFmt (${width}x${height})")
            }
            return out.toByteArray()
        } finally {
            dstBitmap.recycle()
            srcBitmap.recycle()
        }
    }
}
