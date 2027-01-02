package com.fraggelabs.podde.data.sync

import org.junit.Assert.assertEquals
import org.junit.Test

class PoddeSyncManagerTest {

    @Test
    fun computeEffectiveSince_preservesZeroForInitialNewDeviceSync() {
        assertEquals(0L, PoddeSyncManager.computeEffectiveSince(0L))
    }

    @Test
    fun computeEffectiveSince_appliesTwoMinuteClockSkewOverlap() {
        val lastSync = 1_766_000_500_000L
        assertEquals(
            lastSync - PoddeSyncManager.CLOCK_SKEW_OVERLAP_MS,
            PoddeSyncManager.computeEffectiveSince(lastSync)
        )
    }

    @Test
    fun computeEffectiveSince_clampsAtZeroForSmallTimestamps() {
        assertEquals(0L, PoddeSyncManager.computeEffectiveSince(30_000L))
    }

    @Test
    fun computeNextSyncCursor_takesEarlierOfServerAndLocalTimeToAvoidClockSkewDrops() {
        val local = 1_766_000_100_000L
        val serverAhead = local + 45_000L
        val serverBehind = local - 45_000L

        assertEquals(local, PoddeSyncManager.computeNextSyncCursor(serverAhead, local))
        assertEquals(serverBehind, PoddeSyncManager.computeNextSyncCursor(serverBehind, local))
        assertEquals(local, PoddeSyncManager.computeNextSyncCursor(0L, local))
    }
}
