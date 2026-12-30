package org.peregrinus.app.data

/**
 * Inclusive canonical ordinal interval used by the persistence layer.
 */
data class OrdinalRange(val firstOrdinal: Int, val lastOrdinal: Int) {
    init {
        require(firstOrdinal >= 0) { "firstOrdinal must be non-negative" }
        require(lastOrdinal >= firstOrdinal) { "lastOrdinal must be >= firstOrdinal" }
    }
}

/**
 * Deterministic normalization of inclusive verse ordinal intervals.
 * Merging overlapping and adjacent ranges guarantees duplicate readings are never double-counted.
 */
object RangeNormalizer {
    fun normalize(ranges: Collection<OrdinalRange>): List<OrdinalRange> {
        if (ranges.isEmpty()) return emptyList()
        val sorted = ranges.sortedWith(
            compareBy<OrdinalRange> { it.firstOrdinal }.thenBy { it.lastOrdinal },
        )
        val merged = mutableListOf<OrdinalRange>()
        var currentFirst = sorted.first().firstOrdinal
        var currentLast = sorted.first().lastOrdinal
        for (range in sorted.drop(1)) {
            if (range.firstOrdinal.toLong() <= currentLast.toLong() + 1L) {
                currentLast = maxOf(currentLast, range.lastOrdinal)
            } else {
                merged += OrdinalRange(currentFirst, currentLast)
                currentFirst = range.firstOrdinal
                currentLast = range.lastOrdinal
            }
        }
        merged += OrdinalRange(currentFirst, currentLast)
        return merged
    }

    fun countUniqueOrdinals(ranges: Collection<OrdinalRange>): Long =
        normalize(ranges).sumOf { it.lastOrdinal.toLong() - it.firstOrdinal.toLong() + 1L }
}
