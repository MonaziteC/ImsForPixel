package com.svenuks.imsforpixel

import org.junit.Assert.*
import org.junit.Test

class RadioSummaryTest {
    private fun channel(rat: Int, role: Int, bw: Int, band: Int = 41) = RadioSummary.Channel(rat, role, band, bw)
    @Test fun lteAnchorIsNotNrCa() {
        val s = RadioSummary.Snapshot(listOf(channel(13, 1, 20_000), channel(20, 2, 100_000)))
        assertEquals(1, s.nrCount)
        assertFalse(s.multiNr)
        assertEquals("lte_anchor_nr_secondary", s.modeEvidence)
        assertEquals(100_000L, s.nrBandwidthKhz)
    }
    @Test fun sameBandDistinctServingRecordsCount() {
        val s = RadioSummary.Snapshot(listOf(channel(20, 1, 100_000), channel(20, 2, 60_000)))
        assertEquals(2, s.nrCount); assertTrue(s.multiNr); assertEquals(160_000L, s.nrBandwidthKhz)
    }
    @Test fun unknownIsNotZeroAndUnknownRoleDoesNotCount() {
        assertNull(RadioSummary.Snapshot(emptyList()).nrCount)
        val s = RadioSummary.Snapshot(listOf(channel(20, 1, 100_000), channel(20, 2, 0), channel(20, 0, 60_000)))
        assertEquals(2, s.nrCount); assertNull(s.nrBandwidthKhz)
    }
    @Test fun bestIsOneSimultaneousObservation() {
        val a = RadioSummary.Snapshot(listOf(channel(20, 1, 100_000)))
        val b = RadioSummary.Snapshot(listOf(channel(20, 1, 60_000), channel(20, 2, 60_000)))
        assertTrue(RadioSummary.better(b, a))
        assertFalse(RadioSummary.better(a, b))
    }
}
