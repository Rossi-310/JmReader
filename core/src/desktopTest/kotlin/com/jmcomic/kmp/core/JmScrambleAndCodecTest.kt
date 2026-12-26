package com.jmcomic.kmp.core

import com.jmcomic.kmp.core.imaging.ImageFormatSniffer
import com.jmcomic.kmp.core.imaging.JmScrambleTool
import com.jmcomic.kmp.core.imaging.PlatformImageCodec
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Canvas
import org.jetbrains.skia.Codec
import org.jetbrains.skia.Data
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Rect
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class JmScrambleAndCodecTest {
    @Test
    fun scrambleNumMatchesThresholdsAndGifBypass() {
        assertEquals(0, JmScrambleTool.getScrambleNum(220980, 100000, "00001", ".webp"))
        assertEquals(0, JmScrambleTool.getScrambleNum(220980, 500000, "00001", ".gif"))
        assertEquals(10, JmScrambleTool.getScrambleNum(220980, 250000, "00001", ".webp"))
        val num = JmScrambleTool.getScrambleNum(220980, 450000, "00001", ".webp")
        assertTrue(num in listOf(2, 4, 6, 8, 10, 12, 14, 16))
    }

    @Test
    fun skiaDescrambleRestoresScrambledStripesExactly() {
        val width = 40
        val height = 103 // 刻意使用不能被 6 整除的高度以测试 over 余数逻辑
        val num = 6

        // 生成带有明确行颜色条带的原始图片
        val original = Bitmap().apply { allocN32Pixels(width, height, opaque = true) }
        val origCanvas = Canvas(original)
        val bandColors = intArrayOf(
            0xFFFF0000.toInt(),
            0xFF00FF00.toInt(),
            0xFF0000FF.toInt(),
            0xFFFFFF00.toInt(),
            0xFFFF00FF.toInt(),
            0xFF00FFFF.toInt(),
        )
        for (y in 0 until height) {
            val c = bandColors[(y * 6) / height]
            val p = Paint().apply { color = c }
            origCanvas.drawRect(Rect.makeXYWH(0f, y.toFloat(), width.toFloat(), 1f), p)
        }

        // 按照逆过程把原图打乱成混淆图
        val slices = JmScrambleTool.computeSlices(height, num)
        val origImg = Image.makeFromBitmap(original)
        val scrambled = Bitmap().apply { allocN32Pixels(width, height, opaque = true) }
        val scCanvas = Canvas(scrambled)
        for (s in slices) {
            scCanvas.drawImageRect(
                origImg,
                Rect.makeXYWH(0f, s.yDst.toFloat(), width.toFloat(), s.sliceHeight.toFloat()),
                Rect.makeXYWH(0f, s.ySrc.toFloat(), width.toFloat(), s.sliceHeight.toFloat()),
                Paint().apply { isAntiAlias = false },
            )
        }
        val scImg = Image.makeFromBitmap(scrambled)
        val scWebp = scImg.encodeToData(EncodedImageFormat.PNG, 100)!!.bytes

        // 调用待测的 PlatformImageCodec 进行反混淆还原
        val restoredBytes = PlatformImageCodec.descrambleImageBytes(scWebp, num, targetExtension = ".png")
        val restoredImg = Image.makeFromEncoded(restoredBytes)
        val restoredBmp = Bitmap().apply { allocN32Pixels(width, height, opaque = true) }
        Canvas(restoredBmp).drawImage(restoredImg, 0f, 0f)

        // 逐行采样断言像素颜色完全一致
        for (y in 0 until height) {
            assertEquals(original.getColor(20, y), restoredBmp.getColor(20, y), "Mismatch at row y=$y")
        }

        restoredBmp.close()
        restoredImg.close()
        scImg.close()
        scrambled.close()
        origImg.close()
        original.close()
    }

    @Test
    fun skiaDescrambleFallsBackFromWebpWhenHeightExceedsWebpLimit() {
        val width = 8
        val height = 16400
        val bmp = Bitmap().apply { allocN32Pixels(width, height, opaque = true) }
        val img = Image.makeFromBitmap(bmp)
        val pngBytes = img.encodeToData(EncodedImageFormat.PNG, 90)!!.bytes
        img.close()
        bmp.close()

        val resultBytes = PlatformImageCodec.descrambleImageBytes(
            encoded = pngBytes,
            sliceNum = 4,
            targetExtension = ".webp",
            quality = 85,
        )
        assertEquals(".jpg", PlatformImageCodec.detectImageExtension(resultBytes))
        val decoded = Image.makeFromEncoded(resultBytes)
        assertEquals(width, decoded.width)
        assertEquals(height, decoded.height)
        decoded.close()
    }

    @Test
    fun animatedGif89aIsDetectedPreservedAndMultiFrameDecodedBySkia() {
        val gifBytes = buildMinimalTwoFrameGif89a()
        assertEquals(".gif", ImageFormatSniffer.detectExtension(gifBytes))
        assertTrue(ImageFormatSniffer.isAnimatedCandidate(gifBytes))

        // 反混淆必须原样保留动图字节
        val untouched = PlatformImageCodec.descrambleImageBytes(
            encoded = gifBytes,
            sliceNum = 10,
            targetExtension = ".gif",
        )
        assertContentEquals(gifBytes, untouched)

        // Skia Codec 应正确解析出 2 帧及其延迟与不同像素颜色
        val data = Data.makeFromBytes(gifBytes)
        val codec = Codec.makeFromData(data)
        try {
            assertEquals(2, codec.frameCount)
            val f0Info = codec.getFrameInfo(0)
            val f1Info = codec.getFrameInfo(1)
            assertEquals(120, f0Info.duration)
            assertEquals(180, f1Info.duration)

            val b0 = Bitmap().apply { allocPixels(codec.imageInfo) }
            val b1 = Bitmap().apply { allocPixels(codec.imageInfo) }
            try {
                codec.readPixels(b0, 0, -1)
                codec.readPixels(b1, 1, -1)
                assertTrue(b0.getColor(0, 0) != b1.getColor(0, 0))
            } finally {
                b1.close()
                b0.close()
            }
        } finally {
            codec.close()
            data.close()
        }
    }

    /**
     * 构造最小合法的 1x1 两帧 GIF89a 动图（第 1 帧红色 120ms，第 2 帧蓝色 180ms，无限循环）。
     */
    private fun buildMinimalTwoFrameGif89a(): ByteArray {
        val bytes = intArrayOf(
            // Header: GIF89a
            0x47, 0x49, 0x46, 0x38, 0x39, 0x61,
            // Logical Screen Descriptor: 1x1, GCT flag (2 colors), bg=0, aspect=0
            0x01, 0x00, 0x01, 0x00, 0x80, 0x00, 0x00,
            // Global Color Table: index 0 = red, index 1 = blue
            0xFF, 0x00, 0x00,
            0x00, 0x00, 0xFF,
            // NETSCAPE2.0 looping extension (infinite)
            0x21, 0xFF, 0x0B,
            0x4E, 0x45, 0x54, 0x53, 0x43, 0x41, 0x50, 0x45, 0x32, 0x2E, 0x30,
            0x03, 0x01, 0x00, 0x00, 0x00,
            // Frame 1 GCE: disposal=2 (restore bg), delay=12 (120ms)
            0x21, 0xF9, 0x04, 0x08, 0x0C, 0x00, 0x00, 0x00,
            // Frame 1 Image Descriptor: 0,0 1x1
            0x2C, 0x00, 0x00, 0x00, 0x00, 0x01, 0x00, 0x01, 0x00, 0x00,
            // Frame 1 LZW data (min code size 2, pixel = 0)
            0x02, 0x02, 0x44, 0x01, 0x00,
            // Frame 2 GCE: disposal=2, delay=18 (180ms)
            0x21, 0xF9, 0x04, 0x08, 0x12, 0x00, 0x00, 0x00,
            // Frame 2 Image Descriptor: 0,0 1x1
            0x2C, 0x00, 0x00, 0x00, 0x00, 0x01, 0x00, 0x01, 0x00, 0x00,
            // Frame 2 LZW data (min code size 2, pixel = 1)
            0x02, 0x02, 0x4C, 0x01, 0x00,
            // Trailer
            0x3B,
        )
        return ByteArray(bytes.size) { bytes[it].toByte() }
    }
}
