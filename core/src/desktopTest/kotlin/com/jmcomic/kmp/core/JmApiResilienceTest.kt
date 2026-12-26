package com.jmcomic.kmp.core

import com.jmcomic.kmp.core.crypto.JmCrypto
import com.jmcomic.kmp.core.model.AppSettings
import com.jmcomic.kmp.core.model.JmAlbumMissingException
import com.jmcomic.kmp.core.model.JmConstants
import com.jmcomic.kmp.core.model.ProxyConfig
import com.jmcomic.kmp.core.model.ProxyMode
import com.jmcomic.kmp.core.network.JmApiClient
import com.jmcomic.kmp.core.network.JmDomainManager
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import java.net.InetSocketAddress
import java.net.Proxy
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class JmApiResilienceTest {
    @Test
    fun albumDetailFailsOverWhenFirstMirrorReturnsEmptyJsonArray() = runTest {
        val domainManager = JmDomainManager(
            initialApiDomains = listOf("stale.mirror.test", "healthy.mirror.test"),
        )
        val client = JmApiClient(domainManager = domainManager)
        val requestedHosts = mutableListOf<String>()

        val mockHttp = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val host = req.url.host
                requestedHosts.add(host)
                val ts = req.header("tokenparam")!!.substringBefore(',')
                val body = if (host == "stale.mirror.test") {
                    """{"code":200,"data":[]}"""
                } else {
                    val albumJson = """
                        {
                          "id": "1501719",
                          "name": "测试漫画详情",
                          "author": ["测试作者"],
                          "description": "简介",
                          "total_views": "100",
                          "likes": "10",
                          "total_photos": "12",
                          "comment_total": "0",
                          "addtime": "1700000000",
                          "series": [],
                          "series_id": "0",
                          "tags": ["全彩"],
                          "works": [],
                          "actors": [],
                          "related_list": [],
                          "liked": false,
                          "is_favorite": false
                        }
                    """.trimIndent()
                    val enc = encryptApiData(albumJson, ts)
                    """{"code":200,"data":"$enc"}"""
                }
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()
        client.overrideHttpClientForTest(mockHttp)

        val detail = client.getAlbumDetail("1501719", useCache = false)
        assertEquals("1501719", detail.id)
        assertEquals("测试漫画详情", detail.name)
        assertEquals(listOf("stale.mirror.test", "healthy.mirror.test"), requestedHosts)
        assertTrue(domainManager.getApiFailCount("stale.mirror.test") >= 1)
        assertEquals("healthy.mirror.test", domainManager.pickBestApiDomain())
    }

    @Test
    fun albumDetailThrowsMissingExceptionWhenAllMirrorsReturnEmptyArray() = runTest {
        val domainManager = JmDomainManager(
            initialApiDomains = listOf("m1.test", "m2.test"),
        )
        val client = JmApiClient(domainManager = domainManager)
        val mockHttp = OkHttpClient.Builder()
            .addInterceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body("""{"code":200,"data":[]}""".toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()
        client.overrideHttpClientForTest(mockHttp)

        assertFailsWith<JmAlbumMissingException> {
            client.getAlbumDetail("99999999", useCache = false)
        }
    }

    @Test
    fun updateSettingsAppliesProxyModesAndResetsDomainFailures() {
        val domainManager = JmDomainManager(initialApiDomains = listOf("a.test", "b.test"))
        val client = JmApiClient(domainManager = domainManager)

        assertEquals(Proxy.NO_PROXY, client.getOkHttpClient().proxy)

        domainManager.recordApiFailure("a.test")
        assertTrue(domainManager.getApiFailCount("a.test") >= 1)

        client.updateSettings(AppSettings(proxy = ProxyConfig(ProxyMode.HTTP, "127.0.0.1", 7890)))
        val httpProxy = client.getOkHttpClient().proxy
        assertEquals(Proxy.Type.HTTP, httpProxy?.type())
        assertEquals(InetSocketAddress("127.0.0.1", 7890), httpProxy?.address())
        assertEquals(0, domainManager.getApiFailCount("a.test"))

        domainManager.recordApiFailure("b.test")
        client.updateSettings(AppSettings(proxy = ProxyConfig(ProxyMode.SOCKS5, "192.168.1.2", 10808)))
        val socksProxy = client.getOkHttpClient().proxy
        assertEquals(Proxy.Type.SOCKS, socksProxy?.type())
        assertEquals(InetSocketAddress("192.168.1.2", 10808), socksProxy?.address())
        assertEquals(0, domainManager.getApiFailCount("b.test"))

        client.updateSettings(AppSettings(proxy = ProxyConfig(ProxyMode.SYSTEM, "192.168.1.2", 10808)))
        assertNull(client.getOkHttpClient().proxy)

        client.updateSettings(AppSettings(proxy = ProxyConfig(ProxyMode.NONE, "192.168.1.2", 10808)))
        assertEquals(Proxy.NO_PROXY, client.getOkHttpClient().proxy)
    }

    private fun encryptApiData(plain: String, ts: String): String {
        val data = plain.toByteArray(Charsets.UTF_8)
        val padLen = 16 - (data.size % 16)
        val padded = ByteArray(data.size + padLen)
        System.arraycopy(data, 0, padded, 0, data.size)
        for (i in data.size until padded.size) {
            padded[i] = padLen.toByte()
        }
        val key = JmCrypto.md5Hex("$ts${JmConstants.APP_DATA_SECRET}").toByteArray(Charsets.UTF_8)
        val cipher = Cipher.getInstance("AES/ECB/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"))
        return Base64.getEncoder().encodeToString(cipher.doFinal(padded))
    }
}
