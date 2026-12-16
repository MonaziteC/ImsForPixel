package com.svenuks.imsforpixel

/** Deliberately distinguishes unknown from zero and LTE+NR from NR+NR. */
internal object RadioSummary {
    data class Channel(val rat: Int, val role: Int, val band: Int, val downKhz: Int,
        val downArfcn: Int = -1, val upArfcn: Int = -1, val upKhz: Int = -1)
    data class Snapshot(val channels: List<Channel>) {
        val serving = channels.filter { it.role == 1 || it.role == 2 }
        val nr = serving.filter { it.rat == 20 }
        val lte = serving.filter { it.rat == 13 }
        val nrCount: Int? = if (nr.isEmpty()) null else nr.size
        val nrBandwidthKhz: Long? = nr.takeIf { it.isNotEmpty() && it.all { c -> c.downKhz in 1..1_000_000 } }
            ?.sumOf { it.downKhz.toLong() }
        val modeEvidence: String = when {
            nr.isEmpty() -> "nr_not_observed"
            lte.any { it.role == 1 } && nr.any { it.role == 2 } -> "lte_anchor_nr_secondary"
            nr.any { it.role == 1 } && lte.isEmpty() -> "nr_primary"
            else -> "nr_observed_mode_unknown"
        }
        val multiNr = nr.size >= 2
    }
    fun better(candidate: Snapshot, prior: Snapshot?): Boolean = prior == null ||
        (candidate.nrCount ?: 0) > (prior.nrCount ?: 0) ||
        ((candidate.nrCount ?: 0) == (prior.nrCount ?: 0) &&
            (candidate.nrBandwidthKhz ?: -1L) > (prior.nrBandwidthKhz ?: -1L))
}
