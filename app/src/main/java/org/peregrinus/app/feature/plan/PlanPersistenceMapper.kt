package org.peregrinus.app.feature.plan

import org.peregrinus.app.data.ReadingPlanEntity

/**
 * Exact bidirectional mapping between [PlanConfiguration] and Room [ReadingPlanEntity].
 */
fun PlanConfiguration.toEntity(updatedAtEpochMillis: Long): ReadingPlanEntity =
    ReadingPlanEntity(
        id = ReadingPlanEntity.SINGLETON_ID,
        startEpochDay = startEpochDay,
        endEpochDay = endEpochDay,
        readingDaysMask = readingDaysMask,
        scheduleMode = scheduleMode,
        cyclePattern = cyclePattern,
        cycleAnchorEpochDay = cycleAnchorEpochDay,
        wordsPerMinute = wordsPerMinute,
        dailyWordLimit = dailyWordLimit,
        marginFraction = marginFraction,
        updatedAtEpochMillis = updatedAtEpochMillis,
    )

fun ReadingPlanEntity.toPlanConfiguration(): PlanConfiguration {
    val schedule = when (scheduleMode) {
        ReadingPlanEntity.SCHEDULE_MODE_WEEKLY -> ReadingSchedule.Weekly(readingDaysMask)
        ReadingPlanEntity.SCHEDULE_MODE_CYCLIC -> ReadingSchedule.Cyclic(
            pattern = requireNotNull(cyclePattern) { "CYCLIC plan requires cyclePattern" },
            anchorEpochDay = requireNotNull(cycleAnchorEpochDay) { "CYCLIC plan requires cycleAnchorEpochDay" },
        )
        else -> throw IllegalArgumentException("Unsupported scheduleMode: $scheduleMode")
    }
    return PlanConfiguration(
        startEpochDay = startEpochDay,
        endEpochDay = endEpochDay,
        schedule = schedule,
        wordsPerMinute = wordsPerMinute,
        dailyWordLimit = dailyWordLimit,
        marginFraction = marginFraction,
    )
}
