package com.jmcomic.kmp.core

import com.jmcomic.kmp.core.crypto.JmCrypto
import com.jmcomic.kmp.core.model.JmConstants
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class JmCryptoTest {
    @Test
    fun md5AndTokenGenerationMatchPythonSpec() {
        val ts = 1700566805L
        val (token, tokenParam) = JmCrypto.tokenAndTokenParam(ts, "1.6.3", JmConstants.APP_TOKEN_SECRET)
        assertEquals("1700566805,1.6.3", tokenParam)
        assertEquals(JmCrypto.md5Hex("1700566805${JmConstants.APP_TOKEN_SECRET}"), token)
        assertEquals(32, token.length)
    }

    @Test
    fun decryptApiDataRoundTripWithPkcs7() {
        val ts = "1700566805"
        val secret = JmConstants.APP_DATA_SECRET
        val plainText = """{"id":350234,"name":"禁漫测试本子"}"""
        val encryptedB64 = encryptAesEcbBase64(plainText, ts, secret)

        val decrypted = JmCrypto.decryptApiData(encryptedB64, ts, secret)
        assertEquals(plainText, decrypted)
    }

    @Test
    fun decryptDomainServerPayloadStripsBomAndParsesServers() {
        val payload = """{"Server":["www.cdnutc.club","https://www.cdngwc.net/"]}"""
        val b64 = encryptAesEcbBase64(payload, "", JmConstants.API_DOMAIN_SERVER_SECRET)
        val rawWithBom = "\uFEFF$b64"

        val domains = JmCrypto.decryptDomainServerPayload(rawWithBom)
        assertEquals(listOf("www.cdnutc.club", "www.cdngwc.net"), domains)
    }

    private fun encryptAesEcbBase64(plain: String, ts: String, secret: String): String {
        val data = plain.toByteArray(Charsets.UTF_8)
        val padLen = 16 - (data.size % 16)
        val padded = ByteArray(data.size + padLen)
        System.arraycopy(data, 0, padded, 0, data.size)
        for (i in data.size until padded.size) {
            padded[i] = padLen.toByte()
        }
        val key = JmCrypto.md5Hex("$ts$secret").toByteArray(Charsets.UTF_8)
        val cipher = Cipher.getInstance("AES/ECB/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"))
        return Base64.getEncoder().encodeToString(cipher.doFinal(padded))
    }
}
