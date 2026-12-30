package org.peregrinus.app.feature.today

import java.time.LocalDate
import org.peregrinus.app.domain.AdaptivePlanner
import org.peregrinus.app.domain.CorpusVerse
import org.peregrinus.app.domain.PlanStatus
import org.peregrinus.app.domain.VerseRange
import org.peregrinus.app.feature.plan.PlanConfiguration

/**
 * Pure presenter connecting real [AdaptivePlanner] (#16) and [PlanConfiguration] (#19)
 * to [TodayUiState] without duplicating planning or persistence logic.
 */
object TodayPlanPresenter {
    fun buildTodayState(
        todayEpochDay: Long,
        corpus: List<CorpusVerse>,
        completed: Collection<VerseRange>,
        plan: PlanConfiguration?,
        corpusVerifiedComplete: Boolean,
        showEstimatedTime: Boolean,
        hasActiveEvents: Boolean = completed.isNotEmpty(),
        recalculatedHint: Boolean = false,
        manualDraft: ManualReadingDraft = ManualReadingDraft(
            readDateText = TodayLogic.formatIsoEpochDay(todayEpochDay),
        ),
        lastUndoBanner: TodayUndoBanner? = null,
        feedbackMessage: String? = null,
    ): TodayUiState {
        if (corpus.isEmpty() || !corpusVerifiedComplete) {
            return TodayLogic.buildNoCorpusState(
                todayEpochDay = todayEpochDay,
                showEstimatedTime = showEstimatedTime,
            ).copy(
                manualDraft = manualDraft,
                lastUndoBanner = lastUndoBanner,
                feedbackMessage = feedbackMessage ?: if (corpus.isNotEmpty()) {
                    "O dataset carregado não possui verificação de completude ou proveniência ARA autorizada (issue #3)."
                } else {
                    null
                },
            )
        }

        val normalizedDone = AdaptivePlanner.normalize(corpusBounded(completed, corpus.size))
        val todayCorpus = corpus.map {
            TodayCorpusVerse(
                ordinal = it.ordinal,
                bookId = it.bookId,
                bookOrder = it.bookOrder,
                chapter = it.chapter,
                verse = it.verse,
                wordCount = it.wordCount,
            )
        }
        val todayDone = normalizedDone.map { TodayOrdinalRange(it.firstOrdinal, it.lastOrdinal) }
        val totalWords = corpus.sumOf { it.wordCount.toLong() }
        val readWords = normalizedDone.sumOf { range ->
            (range.firstOrdinal..range.lastOrdinal).sumOf { corpus[it].wordCount.toLong() }
        }

        if (plan == null) {
            return TodayUiState(
                todayEpochDay = todayEpochDay,
                status = TodayPlanStatus.NO_PLAN,
                corpusComplete = true,
                showEstimatedTime = showEstimatedTime,
                totalReadWords = readWords,
                totalCorpusWords = totalWords,
                manualDraft = manualDraft,
                lastUndoBanner = lastUndoBanner,
                feedbackMessage = feedbackMessage,
            )
        }

        // Respect future plan.startEpochDay: never emit reading suggestions before the plan starts.
        if (todayEpochDay < plan.startEpochDay) {
            if (readWords >= totalWords) {
                return TodayUiState(
                    todayEpochDay = todayEpochDay,
                    status = TodayPlanStatus.COMPLETE,
                    corpusComplete = true,
                    wordsPerMinute = plan.wordsPerMinute,
                    showEstimatedTime = showEstimatedTime,
                    totalReadWords = readWords,
                    totalCorpusWords = totalWords,
                    manualDraft = manualDraft,
                    lastUndoBanner = lastUndoBanner,
                    feedbackMessage = feedbackMessage,
                )
            }
            val firstValidDay = plan.schedule.readingDaysBetween(plan.startEpochDay, plan.endEpochDay).firstOrNull()
            return TodayUiState(
                todayEpochDay = todayEpochDay,
                status = if (firstValidDay == null) TodayPlanStatus.NO_READING_DAYS else TodayPlanStatus.REST_DAY,
                corpusComplete = true,
                recommendedEpochDay = firstValidDay,
                wordsPerMinute = plan.wordsPerMinute,
                showEstimatedTime = showEstimatedTime,
                totalReadWords = readWords,
                totalCorpusWords = totalWords,
                manualDraft = manualDraft,
                lastUndoBanner = lastUndoBanner,
                feedbackMessage = feedbackMessage,
            )
        }

        val adaptive = try {
            AdaptivePlanner.plan(
                corpus = corpus,
                completed = normalizedDone,
                today = LocalDate.ofEpochDay(todayEpochDay),
                endDate = LocalDate.ofEpochDay(plan.endEpochDay),
                schedule = plan.schedule,
                dailyWordLimit = plan.dailyWordLimit,
                margin = plan.marginFraction,
            )
        } catch (error: IllegalArgumentException) {
            return TodayLogic.buildNoCorpusState(
                todayEpochDay = todayEpochDay,
                showEstimatedTime = showEstimatedTime,
            ).copy(
                manualDraft = manualDraft,
                lastUndoBanner = lastUndoBanner,
                feedbackMessage = "Dataset inválido: ${error.message ?: "verifique a ordenação canônica"}.",
            )
        }

        val baseState = TodayUiState(
            todayEpochDay = todayEpochDay,
            status = TodayPlanStatus.ACTIVE,
            corpusComplete = true,
            wordsPerMinute = plan.wordsPerMinute,
            showEstimatedTime = showEstimatedTime,
            totalReadWords = readWords,
            totalCorpusWords = totalWords,
            manualDraft = manualDraft,
            lastUndoBanner = lastUndoBanner,
            feedbackMessage = feedbackMessage,
        )

        return when (adaptive.status) {
            PlanStatus.COMPLETE -> baseState.copy(
                status = TodayPlanStatus.COMPLETE,
            )
            PlanStatus.NO_READING_DAYS -> baseState.copy(
                status = TodayPlanStatus.NO_READING_DAYS,
            )
            PlanStatus.OVER_LIMIT -> baseState.copy(
                status = TodayPlanStatus.OVER_LIMIT,
                suggestedEndEpochDay = adaptive.suggestedEndDate?.toEpochDay(),
                minimumDailyWordLimit = adaptive.minimumDailyWordLimit,
            )
            PlanStatus.DEADLINE_PASSED -> {
                val nextEpochDay = adaptive.readings.firstOrNull()?.date?.toEpochDay()
                val rangesOnDate = if (nextEpochDay != null) {
                    adaptive.readings
                        .filter { it.date.toEpochDay() == nextEpochDay }
                        .map { TodayOrdinalRange(it.range.firstOrdinal, it.range.lastOrdinal) }
                } else {
                    emptyList()
                }
                val segments = if (nextEpochDay != null) {
                    TodayLogic.buildRecommendedSegments(todayCorpus, rangesOnDate, todayDone, nextEpochDay)
                } else {
                    emptyList()
                }
                baseState.copy(
                    status = TodayPlanStatus.DEADLINE_PASSED,
                    recommendedEpochDay = nextEpochDay,
                    recommendedSegments = segments,
                    suggestedEndEpochDay = adaptive.suggestedEndDate?.toEpochDay(),
                    recalculated = true,
                )
            }
            PlanStatus.ACTIVE -> {
                val todayRanges = adaptive.readings
                    .filter { it.date.toEpochDay() == todayEpochDay }
                    .map { TodayOrdinalRange(it.range.firstOrdinal, it.range.lastOrdinal) }
                if (todayRanges.isNotEmpty()) {
                    baseState.copy(
                        status = TodayPlanStatus.ACTIVE,
                        recommendedEpochDay = todayEpochDay,
                        recommendedSegments = TodayLogic.buildRecommendedSegments(
                            todayCorpus,
                            todayRanges,
                            todayDone,
                            todayEpochDay,
                        ),
                        recalculated = recalculatedHint || hasActiveEvents,
                    )
                } else {
                    baseState.copy(
                        status = TodayPlanStatus.REST_DAY,
                        recommendedEpochDay = adaptive.readings.firstOrNull()?.date?.toEpochDay(),
                        recommendedSegments = emptyList(),
                        recalculated = recalculatedHint || hasActiveEvents,
                    )
                }
            }
        }
    }

    private fun corpusBounded(ranges: Collection<VerseRange>, corpusSize: Int): List<VerseRange> =
        ranges.filter { it.lastOrdinal < corpusSize }
}
