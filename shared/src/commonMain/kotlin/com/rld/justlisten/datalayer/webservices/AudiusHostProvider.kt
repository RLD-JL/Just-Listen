package com.rld.justlisten.datalayer.webservices

import co.touchlab.kermit.Logger
import com.rld.justlisten.datalayer.utils.Constants
import com.rld.justlisten.util.SessionLock
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
private data class AudiusDiscoveryNodesResponse(
    @SerialName("data") val data: List<String> = emptyList(),
)

/**
 * Manages Audius API discovery host selection and content node fallback with
 * per-host circuit breakers.
 *
 * - Starts with [primaryHost] ([Constants.BASEURL]) followed by curated fallback
 *   gateways and dynamically discovered nodes from `https://api.audius.co`.
 * - If a host fails [failureThreshold] consecutive times (5xx or network error),
 *   it enters cooldown for [cooldownMs] and traffic rotates to the next healthy host.
 * - If every host is cooling down, falls back to [primaryHost].
 */
class AudiusHostProvider(
    private val primaryHost: String = Constants.BASEURL,
    initialApiHosts: List<String> = Constants.FALLBACK_API_HOSTS,
    initialContentHosts: List<String> = Constants.FALLBACK_CONTENT_HOSTS,
    private val failureThreshold: Int = DEFAULT_FAILURE_THRESHOLD,
    private val cooldownMs: Long = DEFAULT_COOLDOWN_MS,
    private val discoveryRefreshIntervalMs: Long = DEFAULT_DISCOVERY_REFRESH_INTERVAL_MS,
    private val nowMs: () -> Long = { kotlin.time.Clock.System.now().toEpochMilliseconds() },
) {
    private data class HostHealth(
        var consecutiveFailures: Int = 0,
        var cooldownUntilMs: Long = 0L,
    )

    private val lock = SessionLock()
    private val discoveryMutex = Mutex()

    private val apiHosts = mutableListOf<String>().apply {
        add(normalizeHost(primaryHost))
        initialApiHosts.map(::normalizeHost).forEach { host ->
            if (host.isNotBlank() && host !in this) add(host)
        }
    }
    private val apiHealth = mutableMapOf<String, HostHealth>()
    private var lastDiscoveryRefreshMs: Long = 0L

    private val contentHosts = mutableListOf<String>().apply {
        initialContentHosts.map(::normalizeHost).forEach { host ->
            if (host.isNotBlank() && host !in this) add(host)
        }
    }
    private val contentHealth = mutableMapOf<String, HostHealth>()

    fun currentHost(): String = lock.withLock {
        val now = nowMs()
        apiHosts.firstOrNull { host -> isHealthyLocked(apiHealth, host, now) }
            ?: normalizeHost(primaryHost)
    }

    fun candidateHosts(): List<String> = lock.withLock {
        val now = nowMs()
        val healthy = apiHosts.filter { isHealthyLocked(apiHealth, it, now) }
        if (healthy.isNotEmpty()) healthy else listOf(normalizeHost(primaryHost))
    }

    fun recordSuccess(host: String) {
        val normalized = normalizeHost(host)
        if (normalized.isBlank()) return
        lock.withLock {
            apiHealth[normalized] = HostHealth(consecutiveFailures = 0, cooldownUntilMs = 0L)
        }
    }

    /**
     * Records a 5xx or network failure for [host]. Returns true if this failure
     * tripped the circuit breaker into cooldown.
     */
    fun recordFailure(host: String): Boolean {
        val normalized = normalizeHost(host)
        if (normalized.isBlank()) return false
        return lock.withLock {
            recordFailureLocked(apiHealth, normalized, nowMs())
        }
    }

    /**
     * Refreshes the discovery node pool from Audius's discovery directory
     * (`https://api.audius.co`) at most once per [discoveryRefreshIntervalMs] unless [force] is true.
     */
    suspend fun refreshDiscoveryNodes(
        httpClient: HttpClient,
        force: Boolean = false,
    ): Boolean {
        val now = nowMs()
        val shouldRefresh = lock.withLock {
            force || lastDiscoveryRefreshMs == 0L || (now - lastDiscoveryRefreshMs) >= discoveryRefreshIntervalMs
        }
        if (!shouldRefresh) return false

        return discoveryMutex.withLock {
            val recheckNow = nowMs()
            val stillNeedsRefresh = lock.withLock {
                force || lastDiscoveryRefreshMs == 0L || (recheckNow - lastDiscoveryRefreshMs) >= discoveryRefreshIntervalMs
            }
            if (!stillNeedsRefresh) return@withLock false

            try {
                val response = httpClient.get(primaryHost) {
                    applyGuestCredentials()
                }
                if (!response.status.isSuccess()) {
                    return@withLock false
                }
                val discovered = response.body<AudiusDiscoveryNodesResponse>()
                    .data
                    .map(::normalizeHost)
                    .filter { it.startsWith("https://") }
                    .distinct()
                if (discovered.isEmpty()) return@withLock false

                lock.withLock {
                    lastDiscoveryRefreshMs = nowMs()
                    discovered.forEach { host ->
                        if (host !in apiHosts) {
                            apiHosts.add(host)
                        }
                    }
                }
                true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Logger.w(e) { "AudiusHostProvider: Failed to refresh discovery nodes" }
                false
            }
        }
    }

    /**
     * Resolves a resilient artwork/content URL by preferring the healthy curated
     * Audius content gateway pool (`creatornode.audius.co`, etc.) over arbitrary
     * community node hostnames returned in API payloads (many of which frequently
     * return 502/503), falling back to the original host only if all curated
     * gateways are in cooldown.
     */
    fun resolveContentUrl(url: String): String {
        if (url.isBlank()) return ""
        val contentIndex = url.indexOf("/content/")
        if (contentIndex == -1) return url

        val contentPath = url.substring(contentIndex)
        val originalHost = normalizeHost(url.substring(0, contentIndex))

        return lock.withLock {
            val now = nowMs()
            val preferredHost = contentHosts.firstOrNull { candidate ->
                isHealthyLocked(contentHealth, candidate, now)
            } ?: originalHost.takeIf {
                it.startsWith("https://") && isHealthyLocked(contentHealth, it, now)
            } ?: contentHosts.firstOrNull()
                ?: Constants.FALLBACK_CONTENT_HOSTS.first()

            "$preferredHost$contentPath"
        }
    }

    /**
     * Returns an ordered, deduplicated list of candidate URLs for an Audius
     * `/content/...` resource, starting with healthy curated content gateways
     * and followed by the original HTTPS host.
     */
    fun contentFallbackUrls(url: String): List<String> {
        if (url.isBlank()) return emptyList()
        val contentIndex = url.indexOf("/content/")
        if (contentIndex == -1) return listOf(url)

        val contentPath = url.substring(contentIndex)
        val originalHost = normalizeHost(url.substring(0, contentIndex))

        return lock.withLock {
            val now = nowMs()
            val candidates = linkedSetOf<String>()

            contentHosts
                .filter { isHealthyLocked(contentHealth, it, now) }
                .forEach { host -> candidates.add("$host$contentPath") }
            if (originalHost.startsWith("https://") && isHealthyLocked(contentHealth, originalHost, now)) {
                candidates.add("$originalHost$contentPath")
            }

            if (candidates.isEmpty()) {
                contentHosts.forEach { host -> candidates.add("$host$contentPath") }
                if (originalHost.startsWith("https://")) {
                    candidates.add("$originalHost$contentPath")
                }
            }
            candidates.toList()
        }
    }

    fun recordContentSuccess(urlOrHost: String) {
        val host = extractHost(urlOrHost)
        if (host.isBlank()) return
        lock.withLock {
            contentHealth[host] = HostHealth(consecutiveFailures = 0, cooldownUntilMs = 0L)
        }
    }

    fun recordContentFailure(urlOrHost: String): Boolean {
        val host = extractHost(urlOrHost)
        if (host.isBlank()) return false
        return lock.withLock {
            recordFailureLocked(contentHealth, host, nowMs())
        }
    }

    private fun isHealthyLocked(
        healthMap: Map<String, HostHealth>,
        host: String,
        now: Long,
    ): Boolean {
        val health = healthMap[host] ?: return true
        if (health.cooldownUntilMs == 0L) return true
        if (now >= health.cooldownUntilMs) {
            health.cooldownUntilMs = 0L
            health.consecutiveFailures = 0
            return true
        }
        return false
    }

    private fun recordFailureLocked(
        healthMap: MutableMap<String, HostHealth>,
        host: String,
        now: Long,
    ): Boolean {
        val health = healthMap.getOrPut(host) { HostHealth() }
        health.consecutiveFailures += 1
        if (health.consecutiveFailures >= failureThreshold) {
            health.cooldownUntilMs = now + cooldownMs
            Logger.w { "AudiusHostProvider: Circuit breaker tripped for $host (${cooldownMs}ms cooldown)" }
            return true
        }
        return false
    }

    private fun extractHost(urlOrHost: String): String {
        val contentIndex = urlOrHost.indexOf("/content/")
        val raw = if (contentIndex != -1) urlOrHost.substring(0, contentIndex) else urlOrHost
        return normalizeHost(raw)
    }

    private fun normalizeHost(host: String): String = host.trim().trimEnd('/')

    companion object {
        const val DEFAULT_FAILURE_THRESHOLD = 3
        const val DEFAULT_COOLDOWN_MS = 60_000L
        const val DEFAULT_DISCOVERY_REFRESH_INTERVAL_MS = 15 * 60_000L

        /**
         * Shared default instance used by model-level content URL helpers
         * (such as [com.rld.justlisten.datalayer.models.toReliableAudiusUrl]).
         */
        val shared: AudiusHostProvider = AudiusHostProvider()
    }
}
