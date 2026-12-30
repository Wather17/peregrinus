package org.peregrinus.app.data

import org.junit.Assert.assertEquals
import org.junit.Test

class RangeNormalizerTest {
    @Test
    fun emptyListNormalizesToEmpty() {
        assertEquals(emptyList<OrdinalRange>(), RangeNormalizer.normalize(emptyList()))
        assertEquals(0L, RangeNormalizer.countUniqueOrdinals(emptyList()))
    }

    @Test
    fun duplicatesAndOverlapsAreMergedWithoutDoubleCounting() {
        val input = listOf(
            OrdinalRange(10, 15),
            OrdinalRange(12, 18),
            OrdinalRange(10, 15),
            OrdinalRange(0, 3),
        )
        assertEquals(
            listOf(OrdinalRange(0, 3), OrdinalRange(10, 18)),
            RangeNormalizer.normalize(input),
        )
        assertEquals(13L, RangeNormalizer.countUniqueOrdinals(input))
    }

    @Test
    fun adjacentRangesAreCoalesced() {
        val input = listOf(
            OrdinalRange(0, 4),
            OrdinalRange(5, 9),
            OrdinalRange(11, 12),
        )
        assertEquals(
            listOf(OrdinalRange(0, 9), OrdinalRange(11, 12)),
            RangeNormalizer.normalize(input),
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun negativeFirstOrdinalIsRejected() {
        OrdinalRange(-1, 2)
    }

    @Test(expected = IllegalArgumentException::class)
    fun invertedRangeIsRejected() {
        OrdinalRange(5, 4)
    }
}
