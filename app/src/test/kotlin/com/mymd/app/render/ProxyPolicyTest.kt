package com.mymd.app.render

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProxyPolicyTest {

    @Test
    fun shortClipAt1080pDoesNotNeedAProxy() {
        assertFalse(ProxyPolicy.needsProxy(durationMs = 12_000L, width = 1920, height = 1080))
        assertFalse(ProxyPolicy.needsProxy(durationMs = 59_999L, width = 1080, height = 1920))
    }

    @Test
    fun sourceLongerThanTenMinutesNeedsAProxy() {
        assertFalse(ProxyPolicy.needsProxy(durationMs = 600_000L, width = 640, height = 360))
        assertTrue(ProxyPolicy.needsProxy(durationMs = 600_001L, width = 640, height = 360))
    }

    @Test
    fun sourceLargerThan4GbNeedsAProxy() {
        assertFalse(
            ProxyPolicy.needsProxy(
                durationMs = 5_000L,
                width = 1920,
                height = 1080,
                sizeBytes = 4L * 1024L * 1024L * 1024L,
            ),
        )
        assertTrue(
            ProxyPolicy.needsProxy(
                durationMs = 5_000L,
                width = 1920,
                height = 1080,
                sizeBytes = 4L * 1024L * 1024L * 1024L + 1L,
            ),
        )
    }

    @Test
    fun resolutionAbove1080pNeedsAProxy() {
        assertTrue(ProxyPolicy.needsProxy(durationMs = 5_000L, width = 3840, height = 2160))
        assertTrue(ProxyPolicy.needsProxy(durationMs = 5_000L, width = 2560, height = 1440))
        assertTrue(ProxyPolicy.needsProxy(durationMs = 5_000L, width = 1080, height = 2160))
        assertFalse(ProxyPolicy.needsProxy(durationMs = 5_000L, width = 0, height = 0))
    }

    @Test
    fun proxySizePreservesAspectAndNeverUpscales() {
        assertEquals(960 to 540, ProxyPolicy.proxySize(1920, 1080))
        assertEquals(540 to 960, ProxyPolicy.proxySize(1080, 1920))
        assertEquals(960 to 540, ProxyPolicy.proxySize(3840, 2160))
        assertEquals(360 to 640, ProxyPolicy.proxySize(360, 640))
    }

    @Test
    fun proxySizeKeepsBothEdgesEven() {
        val (width, height) = ProxyPolicy.proxySize(1919, 1079)
        assertEquals(0, width % 2)
        assertEquals(0, height % 2)
    }

    @Test
    fun cacheKeyIsStableAndIncludesSize() {
        val hash = "A1B2C3D4E5F60718293A4B5C6D7E8F90"
        val key = ProxyPolicy.cacheKey(hash, 12_345L)
        assertEquals(key, ProxyPolicy.cacheKey(hash, 12_345L))
        assertEquals(ProxyPolicy.cacheKey(hash.lowercase(), 12_345L), key)
        assertTrue(key.startsWith("a1b2c3d4e5f60718293a4b5c6d7e8f90-"))
        assertTrue(key.endsWith(".mp4"))
        assertFalse(key == ProxyPolicy.cacheKey(hash, 12_346L))
    }

    @Test
    fun cacheKeySurvivesADifferentPathWithTheSameContent() {
        // Only the content hash and size go into the key, so copies collide.
        val hash = "feedface"
        assertEquals(ProxyPolicy.cacheKey(hash, 7L), ProxyPolicy.cacheKey(hash, 7L))
    }

    @Test
    fun blankHashStillProducesASafeFilename() {
        val key = ProxyPolicy.cacheKey("", 1L)
        assertTrue(key.startsWith("source-"))
        assertFalse(key.contains('/'))
    }
}
