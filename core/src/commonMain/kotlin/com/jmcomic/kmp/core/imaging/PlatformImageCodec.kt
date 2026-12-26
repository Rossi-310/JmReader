package com.jmcomic.kmp.core.imaging

expect object PlatformImageCodec {
    /**
     * 对图片执行切片还原并按需要转码（targetExtension 可为 ".webp" / ".jpg" / ".png"，null 表示保持原格式）。
     */
    fun descrambleImageBytes(
        encoded: ByteArray,
        sliceNum: Int,
        targetExtension: String? = null,
        quality: Int = 92,
    ): ByteArray

    /**
     * 判断魔术字节对应的图片后缀（如 ".webp", ".jpg", ".png", ".gif"）。
     */
    fun detectImageExtension(bytes: ByteArray): String
}
