package com.rld.justlisten.datalayer.webservices

import com.rld.justlisten.datalayer.utils.Constants
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AudiusHostProviderTest {

    @Test
    fun defaultsToPrimaryHostAndCuratedFallbackOrder() {
        val provider = AudiusHostProvider()
        assertEquals(Constants.BASEURL, provider.currentHost())
        assertEquals(Constants.FALLBACK_API_HOSTS, provider.candidateHosts())
    }

    @Test
    fun threeConsecutiveFailuresTripCircuitBreakerAndRotateToNextHost() {
        var now = 10_000L
        val hosts = listOf(
            "https://primary.audius.test",
            "https://backup1.audius.test",
            "https://backup2.audius.test",
        )
        val provider = AudiusHostProvider(
            primaryHost = hosts[0],
            initialApiHosts = hosts,
            failureThreshold = 3,
            cooldownMs = 60_000L,
            nowMs = { now },
        )

        assertEquals(hosts[0], provider.currentHost())

        // 2 failures do not trip the breaker; success resets the counter
        assertFalse(provider.recordFailure(hosts[0]))
        assertFalse(provider.recordFailure(hosts[0]))
        assertEquals(hosts[0], provider.currentHost())

        provider.recordSuccess(hosts[0])
        assertFalse(provider.recordFailure(hosts[0]))
        assertFalse(provider.recordFailure(hosts[0]))
        assertEquals(hosts[0], provider.currentHost())

        // 3rd consecutive failure trips breaker and rotates to backup1
        assertTrue(provider.recordFailure(hosts[0]))
        assertEquals(hosts[1], provider.currentHost())
        assertEquals(listOf(hosts[1], hosts[2]), provider.candidateHosts())
    }

    @Test
    fun hostRecoversAfterSixtySecondCooldown() {
        var now = 100_000L
        val primary = "https://primary.audius.test"
        val backup = "https://backup.audius.test"
        val provider = AudiusHostProvider(
            primaryHost = primary,
            initialApiHosts = listOf(primary, backup),
            failureThreshold = 3,
            cooldownMs = 60_000L,
            nowMs = { now },
        )

        repeat(3) { provider.recordFailure(primary) }
        assertEquals(backup, provider.currentHost())

        // Just before 60s expires -> still cooling down
        now += 59_999L
        assertEquals(backup, provider.currentHost())

        // At 60s -> primary recovers and becomes active again
        now += 1L
        assertEquals(primary, provider.currentHost())
        assertEquals(listOf(primary, backup), provider.candidateHosts())
    }

    @Test
    fun fallsBackToPrimaryHostWhenAllHostsAreCoolingDown() {
        var now = 50_000L
        val hosts = listOf(
            "https://primary.audius.test",
            "https://backup1.audius.test",
        )
        val provider = AudiusHostProvider(
            primaryHost = hosts[0],
            initialApiHosts = hosts,
            failureThreshold = 3,
            cooldownMs = 60_000L,
            nowMs = { now },
        )

        hosts.forEach { host -> repeat(3) { provider.recordFailure(host) } }

        assertEquals(hosts[0], provider.currentHost())
        assertEquals(listOf(hosts[0]), provider.candidateHosts())
    }

    @Test
    fun resolveContentUrlAndFallbackUrlsRespectContentCircuitBreakers() {
        var now = 1_000L
        val contentHosts = listOf(
            "https://cn1.audius.test",
            "https://cn2.audius.test",
            "https://cn3.audius.test",
        )
        val provider = AudiusHostProvider(
            initialContentHosts = contentHosts,
            failureThreshold = 3,
            cooldownMs = 60_000L,
            nowMs = { now },
        )

        // Blank & non-/content/ URLs pass through safely
        assertEquals("", provider.resolveContentUrl("   "))
        assertEquals(emptyList(), provider.contentFallbackUrls(""))
        assertEquals("https://example.com/avatar.png", provider.resolveContentUrl("https://example.com/avatar.png"))
        assertEquals(
            listOf("https://example.com/avatar.png"),
            provider.contentFallbackUrls("https://example.com/avatar.png"),
        )

        // Healthy curated gateways come first (avoiding flaky community nodes), followed by original HTTPS host
        val originalUrl = "https://origin-cn.audius.test/content/cid123/480x480.jpg"
        assertEquals("https://cn1.audius.test/content/cid123/480x480.jpg", provider.resolveContentUrl(originalUrl))
        assertEquals(
            listOf(
                "https://cn1.audius.test/content/cid123/480x480.jpg",
                "https://cn2.audius.test/content/cid123/480x480.jpg",
                "https://cn3.audius.test/content/cid123/480x480.jpg",
                "https://origin-cn.audius.test/content/cid123/480x480.jpg",
            ),
            provider.contentFallbackUrls(originalUrl),
        )

        // Trip breaker on cn1 -> rotates to cn2 and omits unhealthy cn1
        repeat(3) { provider.recordContentFailure("https://cn1.audius.test") }
        assertEquals("https://cn2.audius.test/content/cid123/480x480.jpg", provider.resolveContentUrl(originalUrl))
        assertEquals(
            listOf(
                "https://cn2.audius.test/content/cid123/480x480.jpg",
                "https://cn3.audius.test/content/cid123/480x480.jpg",
                "https://origin-cn.audius.test/content/cid123/480x480.jpg",
            ),
            provider.contentFallbackUrls(originalUrl),
        )

        // Trip cn2 and cn3 -> falls back to healthy origin host
        repeat(3) { provider.recordContentFailure("https://cn2.audius.test") }
        repeat(3) { provider.recordContentFailure("https://cn3.audius.test") }
        assertEquals(originalUrl, provider.resolveContentUrl(originalUrl))

        // Trip origin too -> contentFallbackUrls still returns full fallback list
        repeat(3) { provider.recordContentFailure(originalUrl) }
        val allCoolingDownFallbacks = provider.contentFallbackUrls(originalUrl)
        assertTrue(allCoolingDownFallbacks.contains("https://cn1.audius.test/content/cid123/480x480.jpg"))
        assertTrue(allCoolingDownFallbacks.contains(originalUrl))

        // After 60s cooldown -> cn1 recovers as preferred content gateway
        now += 60_000L
        assertEquals("https://cn1.audius.test/content/cid123/480x480.jpg", provider.resolveContentUrl(originalUrl))
    }
}
