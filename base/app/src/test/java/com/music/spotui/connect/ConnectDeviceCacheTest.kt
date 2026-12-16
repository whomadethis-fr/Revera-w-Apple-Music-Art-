// Myspoti / Revera (https://github.com/kota-zo/myspoti), GPL-3.0.
package com.music.spotui.connect

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ConnectDeviceCacheTest {

    @Test
    fun genericEchoDotReportNeverOverwritesSavedRoomName() {
        val cache = ConnectDeviceCacheCore()

        // First seen when connected via Spotify app: friendly room name saved
        val initial = cache.observeAndResolve(
            id = "echo-123",
            rawName = "Kaden's Room",
            type = "SPEAKER",
            isActive = true,
            brandModel = "Amazon Echo Dot",
            nowMs = 1_000L,
        )
        assertEquals("Kaden's Room", initial)

        // Subsequent polls report generic hardware/model strings -> must keep "Kaden's Room"
        assertEquals(
            "Kaden's Room",
            cache.observeAndResolve(
                id = "echo-123",
                rawName = "Echo Dot",
                type = "SPEAKER",
                isActive = false,
                brandModel = "Amazon Echo Dot",
                nowMs = 2_000L,
            ),
        )
        assertEquals(
            "Kaden's Room",
            cache.observeAndResolve(
                id = "echo-123",
                rawName = "Amazon Echo Dot",
                type = "SPEAKER",
                isActive = false,
                brandModel = "Amazon Echo Dot",
                nowMs = 3_000L,
            ),
        )
        assertEquals(
            "Kaden's Room",
            cache.resolveName(id = "echo-123", rawName = "Speaker", type = "SPEAKER"),
        )
    }

    @Test
    fun persistsFriendlyAndCustomNamesAcrossJsonReload() {
        val cache = ConnectDeviceCacheCore()
        cache.observeAndResolve(
            id = "dev-1",
            rawName = "Echo Dot",
            type = "SPEAKER",
            isActive = false,
            nowMs = 100L,
        )
        // Friendly name later arrives when active in Spotify app
        cache.recordConnected(
            id = "dev-1",
            name = "Kaden's Room",
            type = "SPEAKER",
            nowMs = 500L,
        )

        val json = cache.toJsonString()
        val restored = ConnectDeviceCacheCore()
        assertTrue(restored.loadFromJson(json))
        assertEquals("Kaden's Room", restored.resolveName("dev-1", "Echo Dot", "SPEAKER"))

        // Explicit user rename overrides and persists, while reset restores detected friendly name
        restored.setCustomName("dev-1", "Kaden Studio", type = "SPEAKER", detectedName = "Kaden's Room")
        assertEquals("Kaden Studio", restored.resolveName("dev-1", "Echo Dot", "SPEAKER"))

        restored.setCustomName("dev-1", "", type = "SPEAKER", detectedName = "Kaden's Room")
        assertEquals("Kaden's Room", restored.resolveName("dev-1", "Echo Dot", "SPEAKER"))
    }

    @Test
    fun recentConnectedRemoteFiltersExcludedAndOrdersMostRecentFirst() {
        val cache = ConnectDeviceCacheCore()
        cache.recordConnected("d-old", "Living Room", "SPEAKER", nowMs = 10_000L)
        cache.recordConnected("d-new", "Kaden's Room", "SPEAKER", nowMs = 50_000L)
        cache.observeAndResolve("d-unconnected", "Kitchen", "SPEAKER", isActive = false, nowMs = 90_000L)

        val recent = cache.recentConnectedRemote(
            excludingIds = setOf("d-active-other"),
            maxAgeMs = 100_000L,
            limit = 5,
            nowMs = 95_000L,
        )
        assertEquals(listOf("d-new", "d-old"), recent.map { it.id })
        assertEquals("Kaden's Room", recent.first().displayName())
    }

    @Test
    fun observeAndResolveThrottlesRapidTimestampChurn() {
        val cache = ConnectDeviceCacheCore()
        cache.observeAndResolve("d-1", "Kaden's Room", "SPEAKER", isActive = true, nowMs = 1_000L)
        // 5 seconds later (< 60s): timestamps stay stable so Compose/SharedPreferences avoid churn
        cache.observeAndResolve("d-1", "Kaden's Room", "SPEAKER", isActive = true, nowMs = 6_000L)
        val steady = cache.get("d-1")!!
        assertEquals(1_000L, steady.lastSeenAtMs)
        assertEquals(1_000L, steady.lastConnectedAtMs)

        // Explicit recordConnected always updates connection timestamp immediately
        cache.recordConnected("d-1", "Kaden's Room", "SPEAKER", nowMs = 10_000L)
        val connected = cache.get("d-1")!!
        assertEquals(10_000L, connected.lastConnectedAtMs)
    }
}
