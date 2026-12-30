package org.peregrinus.app.feature.plan

/**
 * Pure Kotlin ISO-8601 calendar date <-> UTC epoch-day conversion (no java.time dependency,
 * compatible with minSdk 23 even before core library desugaring is merged).
 */
object IsoEpochDate {
    private val ISO_DATE_REGEX = Regex("^(\\d{4})-(\\d{2})-(\\d{2})$")

    fun parseOrNull(text: String): Long? {
        val match = ISO_DATE_REGEX.matchEntire(text.trim()) ?: return null
        val year = match.groupValues[1].toLongOrNull() ?: return null
        val month = match.groupValues[2].toIntOrNull() ?: return null
        val day = match.groupValues[3].toIntOrNull() ?: return null
        if (month !in 1..12) return null
        val maxDay = daysInMonth(year, month)
        if (day !in 1..maxDay) return null
        return daysFromCivil(year, month, day)
    }

    fun format(epochDay: Long): String {
        val shifted = epochDay + 719_468L
        val era = floorDiv(shifted, 146_097L)
        val doe = (shifted - era * 146_097L).toInt()
        val yoe = (doe - doe / 1_460 + doe / 36_524 - doe / 146_096) / 365
        val y = yoe + era * 400L
        val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
        val mp = (5 * doy + 2) / 153
        val day = doy - (153 * mp + 2) / 5 + 1
        val month = mp + if (mp < 10) 3 else -9
        val year = y + if (month <= 2) 1L else 0L
        val yearStr = if (year < 0L) "-${(-year).toString().padStart(4, '0')}" else year.toString().padStart(4, '0')
        return "$yearStr-${month.toString().padStart(2, '0')}-${day.toString().padStart(2, '0')}"
    }

    /** Returns ISO day of week: 1 = Monday .. 7 = Sunday. */
    fun isoDayOfWeek(epochDay: Long): Int =
        floorMod(epochDay + 3L, 7L).toInt() + 1

    fun isLeapYear(year: Long): Boolean =
        (year % 4L == 0L && year % 100L != 0L) || year % 400L == 0L

    fun daysInMonth(year: Long, month: Int): Int = when (month) {
        1, 3, 5, 7, 8, 10, 12 -> 31
        4, 6, 9, 11 -> 30
        2 -> if (isLeapYear(year)) 29 else 28
        else -> throw IllegalArgumentException("Month must be 1..12, got $month")
    }

    private fun daysFromCivil(year: Long, month: Int, day: Int): Long {
        val adjustedYear = if (month <= 2) year - 1L else year
        val era = floorDiv(adjustedYear, 400L)
        val yoe = adjustedYear - era * 400L
        val doy = (153 * (month + if (month > 2) -3 else 9) + 2) / 5 + day - 1
        val doe = yoe * 365L + yoe / 4L - yoe / 100L + doy
        return era * 146_097L + doe - 719_468L
    }

    private fun floorDiv(a: Long, b: Long): Long {
        val q = a / b
        val r = a % b
        return if (r != 0L && ((a xor b) < 0L)) q - 1L else q
    }

    private fun floorMod(a: Long, b: Long): Long = a - floorDiv(a, b) * b
}

/**
 * Pure reading availability recurrence model aligned with the persistence contract
 * in PR #17 (ReadingPlanEntity: WEEKLY bitmask or CYCLIC '0'/'1' pattern + anchorEpochDay).
 */
sealed interface ReadingSchedule {
    val modeName: String

    fun isReadingDay(epochDay: Long): Boolean

    fun readingDaysBetween(startEpochDay: Long, endEpochDay: Long): List<Long> {
        if (endEpochDay < startEpochDay) return emptyList()
        return buildList {
            var day = startEpochDay
            while (day <= endEpochDay) {
                if (isReadingDay(day)) add(day)
                if (day == Long.MAX_VALUE) break
                day++
            }
        }
    }

    fun countReadingDaysBetween(startEpochDay: Long, endEpochDay: Long): Int =
        readingDaysBetween(startEpochDay, endEpochDay).size

    /**
     * Weekly availability represented as a 7-bit mask:
     * bit 0 (1) = Monday, bit 1 (2) = Tuesday, ..., bit 6 (64) = Sunday.
     */
    data class Weekly(val readingDaysMask: Int) : ReadingSchedule {
        init {
            require(readingDaysMask in 1..ALL_DAYS_MASK) {
                "readingDaysMask must select at least one day (1..$ALL_DAYS_MASK)"
            }
        }

        override val modeName: String = MODE_WEEKLY

        override fun isReadingDay(epochDay: Long): Boolean {
            val bit = maskForIsoDayOfWeek(IsoEpochDate.isoDayOfWeek(epochDay))
            return (readingDaysMask and bit) != 0
        }

        companion object {
            const val ALL_DAYS_MASK: Int = 0b1111111

            fun maskForIsoDayOfWeek(isoDayOfWeek: Int): Int {
                require(isoDayOfWeek in 1..7) { "isoDayOfWeek must be in 1..7" }
                return 1 shl (isoDayOfWeek - 1)
            }

            fun toggleIsoDay(currentMask: Int, isoDayOfWeek: Int): Int =
                (currentMask and ALL_DAYS_MASK) xor maskForIsoDayOfWeek(isoDayOfWeek)

            fun isIsoDaySelected(mask: Int, isoDayOfWeek: Int): Boolean =
                (mask and maskForIsoDayOfWeek(isoDayOfWeek)) != 0
        }
    }

    /**
     * Cyclic availability anchored on [anchorEpochDay].
     * Each character in [pattern] represents one calendar day starting at the anchor:
     * '1' = reading day, '0' = rest day. Works symmetrically before and after the anchor.
     */
    data class Cyclic(
        val pattern: String,
        val anchorEpochDay: Long,
    ) : ReadingSchedule {
        init {
            require(pattern.isNotEmpty() && pattern.all { it == '0' || it == '1' } && pattern.contains('1')) {
                "pattern must contain only '0' or '1' with at least one reading day"
            }
        }

        override val modeName: String = MODE_CYCLIC

        override fun isReadingDay(epochDay: Long): Boolean {
            val length = pattern.length.toLong()
            val offset = epochDay - anchorEpochDay
            val rem = offset % length
            val index = if (rem < 0L) (rem + length).toInt() else rem.toInt()
            return pattern[index] == '1'
        }
    }

    companion object {
        const val MODE_WEEKLY: String = "WEEKLY"
        const val MODE_CYCLIC: String = "CYCLIC"
        const val SHIFT_12X36_READ_ON_SHIFT_PATTERN: String = "10"
        const val SHIFT_12X36_READ_ON_OFF_PATTERN: String = "01"

        /**
         * Builds a 12x36 alternating schedule anchored at [anchorEpochDay].
         * - [readOnShiftDay] = true -> reads on the anchor day and every 2nd day ("10").
         * - [readOnShiftDay] = false -> rests on the anchor day and reads on alternate off-days ("01").
         */
        fun shift12x36(anchorEpochDay: Long, readOnShiftDay: Boolean = true): Cyclic =
            Cyclic(
                pattern = if (readOnShiftDay) SHIFT_12X36_READ_ON_SHIFT_PATTERN else SHIFT_12X36_READ_ON_OFF_PATTERN,
                anchorEpochDay = anchorEpochDay,
            )
    }
}
