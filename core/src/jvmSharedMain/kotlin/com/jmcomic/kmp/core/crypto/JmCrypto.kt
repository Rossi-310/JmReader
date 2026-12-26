package com.jmcomic.kmp.core.crypto

import com.jmcomic.kmp.core.model.JmConstants
import com.jmcomic.kmp.core.model.JmException
import com.jmcomic.kmp.core.util.JmTextParser
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.security.MessageDigest
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

actual object JmCrypto {
    private val json = Json { ignoreUnknownKeys = true }

    actual fun md5Hex(text: String): String {
        val digest = MessageDigest.getInstance("MD5").digest(text.toByteArray(Charsets.UTF_8))
        val chars = CharArray(digest.size * 2)
        val hex = "0123456789abcdef"
        for (i in digest.indices) {
            val v = digest[i].toInt() and 0xFF
            chars[i * 2] = hex[v ushr 4]
            chars[i * 2 + 1] = hex[v and 0x0F]
        }
        return String(chars)
    }

    actual fun tokenAndTokenParam(
        tsSeconds: Long,
        appVersion: String,
        secret: String,
    ): Pair<String, String> {
        val token = md5Hex("$tsSeconds$secret")
        val tokenParam = "$tsSeconds,$appVersion"
        return token to tokenParam
    }

    actual fun decryptApiData(
        encodedBase64: String,
        tsSeconds: String,
        secret: String,
    ): String {
        val cleaned = encodedBase64.trim()
        if (cleaned.isEmpty()) return ""

        val cipherBytes = try {
            Base64.getMimeDecoder().decode(cleaned)
        } catch (e: IllegalArgumentException) {
            throw JmException("API 响应 Base64 解码失败", e)
        }

        if (cipherBytes.isEmpty() || cipherBytes.size % 16 != 0) {
            throw JmException("API 密文长度异常: ${cipherBytes.size}")
        }

        val keyBytes = md5Hex("$tsSeconds$secret").toByteArray(Charsets.UTF_8)
        val cipher = Cipher.getInstance("AES/ECB/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(keyBytes, "AES"))
        val plain = cipher.doFinal(cipherBytes)

        val pad = plain.last().toInt() and 0xFF
        val endIndex = if (pad in 1..16 && pad <= plain.size) {
            plain.size - pad
        } else {
            throw JmException("API AES 解密 PKCS#7 padding 校验失败: pad=$pad")
        }

        return String(plain, 0, endIndex, Charsets.UTF_8)
    }

    actual fun decryptDomainServerPayload(rawText: String): List<String> {
        var start = 0
        while (start < rawText.length && rawText[start].code > 0x7F) {
            start++
        }
        val asciiPayload = rawText.substring(start).trim()
        if (asciiPayload.isEmpty()) return emptyList()

        val decryptedJson = decryptApiData(
            encodedBase64 = asciiPayload,
            tsSeconds = "",
            secret = JmConstants.API_DOMAIN_SERVER_SECRET,
        )
        val obj = (json.parseToJsonElement(decryptedJson) as? JsonObject) ?: return emptyList()
        val serverArray = (obj["Server"] as? JsonArray) ?: return emptyList()
        return serverArray
            .mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
            .map { JmTextParser.normalizeDomain(it) }
            .filter { it.isNotBlank() }
            .distinct()
    }
}
