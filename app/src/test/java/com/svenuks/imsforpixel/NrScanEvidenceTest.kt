package com.svenuks.imsforpixel

import org.junit.Assert.*
import org.junit.Test

class NrScanEvidenceTest {
    @Test fun n79RangeEdges() {
        assertEquals("arfcn_candidate", NrScanEvidence.n79(intArrayOf(), 693334))
        assertEquals("arfcn_candidate", NrScanEvidence.n79(intArrayOf(), 733333))
        assertEquals("not_observed", NrScanEvidence.n79(intArrayOf(), 693333))
        assertEquals("not_observed", NrScanEvidence.n79(intArrayOf(), 733334))
    }
    @Test fun invalidBandSentinelsAreMissingNotConflicting() {
        assertEquals("arfcn_candidate", NrScanEvidence.n79(intArrayOf(0), 700000))
        assertEquals("arfcn_candidate", NrScanEvidence.n79(intArrayOf(-1, 0, Int.MAX_VALUE), 700000))
        assertArrayEquals(intArrayOf(41), NrScanEvidence.validBands(intArrayOf(0, 41, -1, 41)))
        assertEquals("conflicting_band_and_arfcn", NrScanEvidence.n79(intArrayOf(0, 41), 700000))
    }
    @Test fun separateExplicitAndConflictingEvidence() {
        assertEquals("reported_band", NrScanEvidence.n79(intArrayOf(79), Int.MAX_VALUE))
        assertEquals("conflicting_band_and_arfcn", NrScanEvidence.n79(intArrayOf(41), 700000))
        assertEquals("not_observed", NrScanEvidence.n79(intArrayOf(), Int.MAX_VALUE))
    }
    @Test fun allNrIsUnrestrictedRequestNotABandLock() {
        assertNull(NrScanEvidence.requestedBands("NR_ALL"))
        assertArrayEquals(intArrayOf(41), NrScanEvidence.requestedBands("N41"))
        assertArrayEquals(intArrayOf(79), NrScanEvidence.requestedBands("N79"))
        assertFalse(NrScanEvidence.isScan("A"))
    }
}
