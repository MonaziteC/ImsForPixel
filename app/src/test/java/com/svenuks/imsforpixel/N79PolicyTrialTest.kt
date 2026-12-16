package com.svenuks.imsforpixel

import org.junit.Assert.*
import org.junit.Test

class N79PolicyTrialTest {
    private val nr=6
    private val lte=N79PolicyTrial.Spec(3,listOf(3,7),emptyList())
    private fun n(b: List<Int>,c: List<Int> = emptyList())=N79PolicyTrial.Spec(nr,b,c)
    @Test fun appendPreservesOtherRatsAndBands(){
        val before=listOf(lte,n(listOf(28,41,78)))
        val p=N79PolicyTrial.plan(before)
        assertEquals("add_n79",p.state)
        assertEquals(listOf(lte,n(listOf(28,41,78,79))),p.trial)
    }
    @Test fun noWritesForAmbiguousOrUnrestricted(){
        for (b in listOf(emptyList(),listOf(lte),listOf(n(emptyList())),
            listOf(n(listOf(41,79))),listOf(n(listOf(41),listOf(504990))),
            listOf(n(listOf(78))),listOf(n(listOf(41)),n(listOf(28))))) {
            assertNull(N79PolicyTrial.plan(b).trial)
        }
    }
}
