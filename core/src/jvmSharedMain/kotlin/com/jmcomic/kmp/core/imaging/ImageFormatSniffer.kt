package com.jmcomic.kmp.core.imaging

object ImageFormatSniffer {
    fun detectExtension(bytes: ByteArray): String {
        if (bytes.size >= 12) {
            if (bytes[0] == 0x52.toByte() && bytes[1] == 0x49.toByte() &&
                bytes[2] == 0x46.toByte() && bytes[3] == 0x46.toByte() &&
                bytes[8] == 0x57.toByte() && bytes[9] == 0x45.toByte() &&
                bytes[10] == 0x42.toByte() && bytes[11] == 0x50.toByte()
            ) return ".webp"
        }
        if (bytes.size >= 8) {
            if (bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() &&
                bytes[2] == 0x4E.toByte() && bytes[3] == 0x47.toByte()
            ) return ".png"
        }
        if (bytes.size >= 3) {
            if (bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte()) {
                return ".jpg"
            }
            if (bytes[0] == 0x47.toByte() && bytes[1] == 0x49.toByte() && bytes[2] == 0x46.toByte()) {
                return ".gif"
            }
        }
        return ".webp"
    }

    /**
     * 快速判断字节流是否可能为动图（GIF87a / GIF89a 或含 ANIM chunk 的 WebP）。
     */
    fun isAnimatedCandidate(bytes: ByteArray): Boolean {
        if (bytes.size >= 6 &&
            bytes[0] == 0x47.toByte() && // G
            bytes[1] == 0x49.toByte() && // I
            bytes[2] == 0x46.toByte() && // F
            bytes[3] == 0x38.toByte() && // 8
            (bytes[4] == 0x37.toByte() || bytes[4] == 0x39.toByte()) && // 7 / 9
            bytes[5] == 0x61.toByte()    // a
        ) {
            return true
        }
        if (bytes.size >= 20 &&
            bytes[0] == 0x52.toByte() && bytes[1] == 0x49.toByte() &&
            bytes[2] == 0x46.toByte() && bytes[3] == 0x46.toByte() &&
            bytes[8] == 0x57.toByte() && bytes[9] == 0x45.toByte() &&
            bytes[10] == 0x42.toByte() && bytes[11] == 0x50.toByte()
        ) {
            val scanLimit = minOf(bytes.size - 4, 256)
            for (i in 12..scanLimit) {
                if (bytes[i] == 'A'.code.toByte() &&
                    bytes[i + 1] == 'N'.code.toByte() &&
                    bytes[i + 2] == 'I'.code.toByte() &&
                    bytes[i + 3] == 'M'.code.toByte()
                ) {
                    return true
                }
            }
        }
        return false
    }
}
