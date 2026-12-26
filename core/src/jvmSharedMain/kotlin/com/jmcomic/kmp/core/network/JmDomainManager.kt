package com.jmcomic.kmp.core.network

import com.jmcomic.kmp.core.model.DomainPingResult
import com.jmcomic.kmp.core.model.JmConstants
import com.jmcomic.kmp.core.util.JmTextParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class JmDomainManager(
    initialApiDomains: List<String> = JmConstants.DEFAULT_API_DOMAINS,
    initialImageDomains: List<String> = JmConstants.DEFAULT_IMAGE_DOMAINS,
) {
    private val _apiDomains = MutableStateFlow(initialApiDomains.map { JmTextParser.normalizeDomain(it) }.filter { it.isNotBlank() }.distinct())
    val apiDomains: StateFlow<List<String>> = _apiDomains.asStateFlow()

    private val _imageDomains = MutableStateFlow(initialImageDomains.map { JmTextParser.normalizeDomain(it) }.filter { it.isNotBlank() }.distinct())
    val imageDomains: StateFlow<List<String>> = _imageDomains.asStateFlow()

    private val apiFailCounts = ConcurrentHashMap<String, AtomicInteger>()
    private val imageFailCounts = ConcurrentHashMap<String, AtomicInteger>()

    fun apiDomainSnapshot(): List<String> = _apiDomains.value
    fun imageDomainSnapshot(): List<String> = _imageDomains.value

    fun replaceApiDomains(domains: List<String>) {
        val cleaned = domains.map { JmTextParser.normalizeDomain(it) }.filter { it.isNotBlank() }.distinct()
        if (cleaned.isNotEmpty()) {
            _apiDomains.value = cleaned
        }
    }

    fun replaceImageDomains(domains: List<String>) {
        val cleaned = domains.map { JmTextParser.normalizeDomain(it) }.filter { it.isNotBlank() }.distinct()
        if (cleaned.isNotEmpty()) {
            _imageDomains.value = cleaned
        }
    }

    fun prependApiDomain(domain: String) {
        val normalized = JmTextParser.normalizeDomain(domain)
        if (normalized.isBlank()) return
        apiFailCounts[normalized]?.set(0)
        _apiDomains.value = listOf(normalized) + _apiDomains.value.filter { it != normalized }
    }

    fun prependImageDomain(domain: String?) {
        if (domain.isNullOrBlank()) return
        val normalized = JmTextParser.normalizeDomain(domain)
        if (normalized.isBlank()) return
        imageFailCounts[normalized]?.set(0)
        val current = _imageDomains.value
        if (current.firstOrNull() != normalized) {
            _imageDomains.value = listOf(normalized) + current.filter { it != normalized }
        }
    }

    fun pickBestApiDomain(exclude: Set<String> = emptySet()): String {
        val list = _apiDomains.value
        require(list.isNotEmpty()) { "API 域名列表为空" }
        val pool = list.filterNot { it in exclude }.ifEmpty { list }
        return pool.minByOrNull { apiFailCounts[it]?.get() ?: 0 } ?: list.first()
    }

    fun pickBestImageDomain(preferred: String? = null, exclude: Set<String> = emptySet()): String {
        val base = buildList {
            if (!preferred.isNullOrBlank()) {
                val p = JmTextParser.normalizeDomain(preferred)
                if (p.isNotBlank()) add(p)
            }
            for (d in _imageDomains.value) {
                if (d !in this) add(d)
            }
        }
        require(base.isNotEmpty()) { "图床域名列表为空" }
        val pool = base.filterNot { it in exclude }.ifEmpty { base }
        return pool.minByOrNull { imageFailCounts[it]?.get() ?: 0 } ?: base.first()
    }

    fun recordApiFailure(domain: String) {
        apiFailCounts.computeIfAbsent(domain) { AtomicInteger(0) }.incrementAndGet()
    }

    fun recordImageFailure(domain: String) {
        imageFailCounts.computeIfAbsent(domain) { AtomicInteger(0) }.incrementAndGet()
    }

    fun resetFailureCounts() {
        apiFailCounts.clear()
        imageFailCounts.clear()
    }

    fun getApiFailCount(domain: String): Int = apiFailCounts[domain]?.get() ?: 0
    fun getImageFailCount(domain: String): Int = imageFailCounts[domain]?.get() ?: 0

    suspend fun pingDomain(
        baseClient: OkHttpClient,
        domain: String,
        isImage: Boolean,
    ): DomainPingResult = withContext(Dispatchers.IO) {
        val normalized = JmTextParser.normalizeDomain(domain)
        val probeClient = baseClient.newBuilder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(6, TimeUnit.SECONDS)
            .callTimeout(8, TimeUnit.SECONDS)
            .build()
        val url = if (isImage) {
            "https://$normalized/media/albums/blank.jpg"
        } else {
            "https://$normalized/"
        }
        val start = System.nanoTime()
        try {
            val req = Request.Builder()
                .url(url)
                .head()
                .header("User-Agent", JmConstants.USER_AGENT_APP)
                .build()
            probeClient.newCall(req).execute().use { resp ->
                val elapsed = (System.nanoTime() - start) / 1_000_000L
                // 只要服务器有 TLS + HTTP 响应（非 52x/50x 超时），认为节点可达
                val ok = resp.code in 200..499
                DomainPingResult(
                    domain = normalized,
                    latencyMs = elapsed,
                    ok = ok,
                    error = if (ok) null else "HTTP ${resp.code}",
                )
            }
        } catch (e: Exception) {
            DomainPingResult(
                domain = normalized,
                latencyMs = null,
                ok = false,
                error = e.message ?: e::class.simpleName,
            )
        }
    }
}
