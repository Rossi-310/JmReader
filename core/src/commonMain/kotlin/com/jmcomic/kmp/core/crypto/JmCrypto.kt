package com.jmcomic.kmp.core.crypto

import com.jmcomic.kmp.core.model.JmConstants

expect object JmCrypto {
    fun md5Hex(text: String): String
    fun tokenAndTokenParam(
        tsSeconds: Long,
        appVersion: String = JmConstants.DEFAULT_APP_VERSION,
        secret: String = JmConstants.APP_TOKEN_SECRET,
    ): Pair<String, String>
    fun decryptApiData(
        encodedBase64: String,
        tsSeconds: String,
        secret: String = JmConstants.APP_DATA_SECRET,
    ): String
    fun decryptDomainServerPayload(rawText: String): List<String>
}
