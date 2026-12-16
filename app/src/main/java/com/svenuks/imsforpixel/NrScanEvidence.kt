package com.svenuks.imsforpixel

/** 3GPP TS 38.104 Table 5.4.2.3-1: frequency-range evidence, not a capability list. */
internal object NrScanEvidence {
    fun isScan(label: String) = label in listOf("N79", "N41", "NR_ALL")
    fun requestedBands(label: String): IntArray? = when (label) {
        "N79" -> intArrayOf(79)
        "N41" -> intArrayOf(41)
        "NR_ALL" -> null
        else -> error("Invalid scan label")
    }
    fun validBands(bands: IntArray): IntArray = bands.filter { it > 0 && it != Int.MAX_VALUE }.distinct().toIntArray()
    fun n79(bands: IntArray, arfcn: Int): String = when {
        79 in validBands(bands) -> "reported_band"
        arfcn in 693334..733333 && validBands(bands).isEmpty() -> "arfcn_candidate"
        arfcn in 693334..733333 -> "conflicting_band_and_arfcn"
        else -> "not_observed"
    }
    // n38/n90 overlap n41. Frequency alone is not proof of an n41 band identifier.
    fun n41FrequencyCandidate(arfcn: Int) = arfcn in 499200..537999
}
