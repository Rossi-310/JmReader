package com.jmcomic.kmp.core.imaging

import com.jmcomic.kmp.core.crypto.JmCrypto
import com.jmcomic.kmp.core.model.JmConstants

data class SliceRect(
    val ySrc: Int,
    val yDst: Int,
    val sliceHeight: Int,
)

object JmScrambleTool {
    /**
     * 计算图片条带分割数量，严格对齐 Python 版 JmImageTool.get_num。
     * 返回 0 表示无需切片还原（如 gif 动图或 aid < scrambleId）。
     */
    fun getScrambleNum(
        scrambleId: Int,
        photoId: Int,
        fileNameWithoutExt: String,
        suffix: String,
    ): Int {
        if (suffix.lowercase().endsWith("gif")) return 0
        if (photoId < scrambleId) return 0
        if (photoId < JmConstants.SCRAMBLE_268850) return 10

        val mod = if (photoId < JmConstants.SCRAMBLE_421926) 10 else 8
        val md5 = JmCrypto.md5Hex("$photoId$fileNameWithoutExt")
        val code = md5.last().code
        return (code % mod) * 2 + 2
    }

    /**
     * 计算还原条带的源/目标纵向偏移区间，严格对齐 JmImageTool.decode_image。
     */
    fun computeSlices(height: Int, num: Int): List<SliceRect> {
        if (num <= 1 || height <= 0) return emptyList()
        val over = height % num
        val baseMove = height / num
        val slices = ArrayList<SliceRect>(num)
        for (i in 0 until num) {
            val ySrc = height - (baseMove * (i + 1)) - over
            val yDst = if (i == 0) 0 else baseMove * i + over
            val sliceHeight = if (i == 0) baseMove + over else baseMove
            slices.add(SliceRect(ySrc = ySrc, yDst = yDst, sliceHeight = sliceHeight))
        }
        return slices
    }
}
