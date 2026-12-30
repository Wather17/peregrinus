package org.peregrinus.app.data.export

import org.peregrinus.app.data.OrdinalRange
import org.peregrinus.app.data.RangeNormalizer

/**
 * Zero-dependency strict JSON v1 codec for local backup/restore.
 *
 * Guarantees:
 * - Size limit checked BEFORE parsing.
 * - Rejects unknown fields, duplicate keys, wrong JSON types, invalid syntax, trailing tokens,
 *   deep nesting, future schema versions, invalid plan/event values, and incoherent ranges.
 * - Never includes biblical text, word counts, or PII.
 * - Import with history/progress fails closed unless the target corpus passes verification
 *   AND matches the backup's canonical reference SHA-256 fingerprint.
 *
 * Note on verifier injection:
 * PR #20 (issue #8) is in review and introduces CorpusCompletenessVerifier. Keep this minimal
 * lambda parameter with fail-closed default `{ false }` until PR #20 merges and issue #3 provides
 * real authorized ARA provenance verification.
 */
object BackupJsonCodec {
    const val SCHEMA_VERSION: Int = 1
    const val MAX_BACKUP_BYTES: Int = 2 * 1024 * 1024 // 2 MiB UTF-8
    const val MAX_EVENTS: Int = 100_000
    const val MAX_RANGES: Int = 100_000
    const val MAX_NESTING_DEPTH: Int = 8
    const val SCHEDULE_MODE_WEEKLY: String = "WEEKLY"
    const val SCHEDULE_MODE_CYCLIC: String = "CYCLIC"
    private const val MAX_MARGIN_FRACTION: Double = 0.9

    val DEFAULT_CORPUS_VERIFIED_COMPLETE: (List<BackupCorpusReference>) -> Boolean = { false }

    private val ROOT_KEYS = setOf(
        "schema_version",
        "corpus_fingerprint",
        "plan",
        "reading_events",
        "completed_ranges",
    )
    private val PLAN_KEYS = setOf(
        "start_epoch_day",
        "end_epoch_day",
        "schedule_mode",
        "reading_days_mask",
        "cycle_pattern",
        "cycle_anchor_epoch_day",
        "words_per_minute",
        "daily_word_limit",
        "margin_fraction",
        "updated_at_epoch_millis",
    )
    private val EVENT_KEYS = setOf(
        "first_ordinal",
        "last_ordinal",
        "read_epoch_day",
        "recorded_at_epoch_millis",
        "reverted",
    )
    private val RANGE_KEYS = setOf("first_ordinal", "last_ordinal")

    fun encode(payload: BackupPayload): BackupResult<String> {
        val validationError = validatePayload(payload)
        if (validationError != null) return validationError

        val sb = StringBuilder(256)
        sb.append('{')
        sb.append("\"schema_version\":").append(payload.schemaVersion)
        sb.append(",\"corpus_fingerprint\":")
        if (payload.corpusFingerprint == null) sb.append("null") else appendJsonString(sb, payload.corpusFingerprint)
        sb.append(",\"plan\":")
        if (payload.plan == null) {
            sb.append("null")
        } else {
            appendPlan(sb, payload.plan)
        }
        sb.append(",\"reading_events\":[")
        payload.readingEvents.forEachIndexed { index, event ->
            if (index > 0) sb.append(',')
            sb.append("{\"first_ordinal\":").append(event.firstOrdinal)
            sb.append(",\"last_ordinal\":").append(event.lastOrdinal)
            sb.append(",\"read_epoch_day\":").append(event.readEpochDay)
            sb.append(",\"recorded_at_epoch_millis\":").append(event.recordedAtEpochMillis)
            sb.append(",\"reverted\":").append(event.reverted)
            sb.append('}')
        }
        sb.append("],\"completed_ranges\":[")
        payload.completedRanges.forEachIndexed { index, range ->
            if (index > 0) sb.append(',')
            sb.append("{\"first_ordinal\":").append(range.firstOrdinal)
            sb.append(",\"last_ordinal\":").append(range.lastOrdinal)
            sb.append('}')
        }
        sb.append("]}")

        val encoded = sb.toString()
        if (encoded.toByteArray(Charsets.UTF_8).size > MAX_BACKUP_BYTES) {
            return BackupResult.Failure(
                BackupErrorCode.PAYLOAD_TOO_LARGE,
                "O backup excede o tamanho máximo permitido ($MAX_BACKUP_BYTES bytes).",
            )
        }
        return BackupResult.Success(encoded)
    }

    fun decode(rawJson: String): BackupResult<BackupPayload> {
        // Check size BEFORE allocating parser structures.
        if (rawJson.length > MAX_BACKUP_BYTES ||
            rawJson.toByteArray(Charsets.UTF_8).size > MAX_BACKUP_BYTES
        ) {
            return BackupResult.Failure(
                BackupErrorCode.PAYLOAD_TOO_LARGE,
                "Arquivo de backup excede o limite de $MAX_BACKUP_BYTES bytes.",
            )
        }

        val parsed = try {
            StrictJsonParser(rawJson).parseDocument()
        } catch (e: StrictJsonException) {
            return BackupResult.Failure(e.code, e.message ?: "JSON inválido.")
        }

        val root = parsed as? JsonValue.Obj
            ?: return BackupResult.Failure(BackupErrorCode.INVALID_TYPE, "O backup deve ser um objeto JSON.")

        val rootKeyError = checkAllowedKeys(root.entries.keys, ROOT_KEYS, "raiz")
        if (rootKeyError != null) return rootKeyError

        val version = when (val r = requireInt(root.entries, "schema_version", "raiz")) {
            is BackupResult.Success -> r.value
            is BackupResult.Failure -> return r
        }
        if (version > SCHEMA_VERSION) {
            return BackupResult.Failure(
                BackupErrorCode.FUTURE_VERSION,
                "Versão de backup futura ($version) não suportada por este aplicativo (suportada: $SCHEMA_VERSION).",
            )
        }
        if (version != SCHEMA_VERSION) {
            return BackupResult.Failure(
                BackupErrorCode.UNSUPPORTED_VERSION,
                "Versão de backup não suportada: $version.",
            )
        }

        val fingerprint = when (val r = optionalNullableString(root.entries, "corpus_fingerprint", "raiz")) {
            is BackupResult.Success -> r.value
            is BackupResult.Failure -> return r
        }

        val plan = when (val r = parseOptionalPlan(root.entries)) {
            is BackupResult.Success -> r.value
            is BackupResult.Failure -> return r
        }

        val events = when (val r = parseEvents(root.entries)) {
            is BackupResult.Success -> r.value
            is BackupResult.Failure -> return r
        }

        val ranges = when (val r = parseRanges(root.entries)) {
            is BackupResult.Success -> r.value
            is BackupResult.Failure -> return r
        }

        val payload = BackupPayload(
            schemaVersion = version,
            corpusFingerprint = fingerprint,
            plan = plan,
            readingEvents = events,
            completedRanges = ranges,
        )
        val validationError = validatePayload(payload)
        if (validationError != null) return validationError

        return BackupResult.Success(payload)
    }

    /**
     * Validates a decoded backup against the target corpus before any database transaction begins.
     * Plan-only / empty backups are allowed without a corpus.
     * Backups with history or progress fail closed unless the target corpus passes
     * [isCorpusVerifiedComplete] AND matches the canonical reference SHA-256 fingerprint.
     */
    fun validateForImport(
        payload: BackupPayload,
        targetCorpus: List<BackupCorpusReference>,
        isCorpusVerifiedComplete: (List<BackupCorpusReference>) -> Boolean = DEFAULT_CORPUS_VERIFIED_COMPLETE,
    ): BackupResult<BackupPayload> {
        val payloadError = validatePayload(payload)
        if (payloadError != null) return payloadError

        if (!payload.hasProgressOrHistory) {
            return BackupResult.Success(payload)
        }

        val expectedFingerprint = payload.corpusFingerprint
            ?: return BackupResult.Failure(
                BackupErrorCode.CORPUS_REQUIRED,
                "Backup com progresso exige corpus_fingerprint.",
            )

        if (targetCorpus.isEmpty()) {
            return BackupResult.Failure(
                BackupErrorCode.CORPUS_REQUIRED,
                "Importar progresso ou histórico exige um corpus carregado e compatível.",
            )
        }

        if (!isCorpusVerifiedComplete(targetCorpus)) {
            return BackupResult.Failure(
                BackupErrorCode.CORPUS_UNVERIFIED,
                "O corpus local não possui verificação de completude ou proveniência ARA autorizada (issue #3).",
            )
        }

        val actualFingerprint = when (val fp = CorpusReferenceFingerprint.compute(targetCorpus)) {
            is BackupResult.Success -> fp.value
            is BackupResult.Failure -> return fp
        }
        if (actualFingerprint != expectedFingerprint) {
            return BackupResult.Failure(
                BackupErrorCode.FINGERPRINT_MISMATCH,
                "O backup não corresponde às referências canônicas do corpus local (fingerprint divergente).",
            )
        }

        val size = targetCorpus.size
        if (payload.readingEvents.any { it.lastOrdinal >= size } ||
            payload.completedRanges.any { it.lastOrdinal >= size }
        ) {
            return BackupResult.Failure(
                BackupErrorCode.RANGE_OUT_OF_BOUNDS,
                "Backup contém ordinais fora dos limites do corpus local.",
            )
        }

        return BackupResult.Success(payload)
    }

    private fun validatePayload(payload: BackupPayload): BackupResult.Failure? {
        if (payload.schemaVersion > SCHEMA_VERSION) {
            return BackupResult.Failure(
                BackupErrorCode.FUTURE_VERSION,
                "Versão futura não suportada: ${payload.schemaVersion}.",
            )
        }
        if (payload.schemaVersion != SCHEMA_VERSION) {
            return BackupResult.Failure(
                BackupErrorCode.UNSUPPORTED_VERSION,
                "Versão não suportada: ${payload.schemaVersion}.",
            )
        }
        if (payload.readingEvents.size > MAX_EVENTS) {
            return BackupResult.Failure(
                BackupErrorCode.PAYLOAD_TOO_LARGE,
                "Número de eventos excede o limite de $MAX_EVENTS.",
            )
        }
        if (payload.completedRanges.size > MAX_RANGES) {
            return BackupResult.Failure(
                BackupErrorCode.PAYLOAD_TOO_LARGE,
                "Número de intervalos excede o limite de $MAX_RANGES.",
            )
        }

        if (payload.corpusFingerprint != null && !CorpusReferenceFingerprint.isValidFingerprint(payload.corpusFingerprint)) {
            return BackupResult.Failure(
                BackupErrorCode.INVALID_VALUE,
                "corpus_fingerprint deve ser SHA-256 hexadecimal minúsculo com 64 caracteres.",
            )
        }
        if (payload.hasProgressOrHistory && payload.corpusFingerprint == null) {
            return BackupResult.Failure(
                BackupErrorCode.CORPUS_REQUIRED,
                "Backup com reading_events ou completed_ranges exige corpus_fingerprint.",
            )
        }

        payload.plan?.let { plan ->
            val planErr = validatePlan(plan)
            if (planErr != null) return planErr
        }

        for (event in payload.readingEvents) {
            if (event.firstOrdinal < 0 || event.lastOrdinal < event.firstOrdinal) {
                return BackupResult.Failure(
                    BackupErrorCode.INVALID_VALUE,
                    "Evento com intervalo ordinal inválido.",
                )
            }
            if (event.recordedAtEpochMillis < 0L) {
                return BackupResult.Failure(
                    BackupErrorCode.INVALID_VALUE,
                    "recorded_at_epoch_millis não pode ser negativo.",
                )
            }
        }

        for ((index, range) in payload.completedRanges.withIndex()) {
            if (range.firstOrdinal < 0 || range.lastOrdinal < range.firstOrdinal) {
                return BackupResult.Failure(
                    BackupErrorCode.INVALID_VALUE,
                    "Intervalo concluído inválido.",
                )
            }
            if (index > 0) {
                val prev = payload.completedRanges[index - 1]
                if (range.firstOrdinal.toLong() <= prev.lastOrdinal.toLong() + 1L) {
                    return BackupResult.Failure(
                        BackupErrorCode.INCOHERENT_RANGES,
                        "completed_ranges deve estar ordenado, sem sobreposição e sem adjacência.",
                    )
                }
            }
        }

        val expectedNormalized = RangeNormalizer.normalize(
            payload.readingEvents
                .filterNot { it.reverted }
                .map { OrdinalRange(it.firstOrdinal, it.lastOrdinal) },
        ).map { BackupOrdinalRange(it.firstOrdinal, it.lastOrdinal) }

        if (payload.completedRanges != expectedNormalized) {
            return BackupResult.Failure(
                BackupErrorCode.INCOHERENT_RANGES,
                "completed_ranges não corresponde à união normalizada dos eventos ativos.",
            )
        }

        return null
    }

    private fun validatePlan(plan: BackupPlan): BackupResult.Failure? {
        if (plan.endEpochDay < plan.startEpochDay) {
            return BackupResult.Failure(BackupErrorCode.INVALID_VALUE, "end_epoch_day < start_epoch_day.")
        }
        if (plan.wordsPerMinute <= 0) {
            return BackupResult.Failure(BackupErrorCode.INVALID_VALUE, "words_per_minute deve ser positivo.")
        }
        if (plan.dailyWordLimit <= 0L) {
            return BackupResult.Failure(BackupErrorCode.INVALID_VALUE, "daily_word_limit deve ser positivo.")
        }
        if (!plan.marginFraction.isFinite() || plan.marginFraction < 0.0 || plan.marginFraction > MAX_MARGIN_FRACTION) {
            return BackupResult.Failure(BackupErrorCode.INVALID_VALUE, "margin_fraction deve estar entre 0.0 e 0.9.")
        }
        if (plan.updatedAtEpochMillis < 0L) {
            return BackupResult.Failure(BackupErrorCode.INVALID_VALUE, "updated_at_epoch_millis não pode ser negativo.")
        }
        return when (plan.scheduleMode) {
            SCHEDULE_MODE_WEEKLY -> {
                if (plan.readingDaysMask !in 1..0x7F) {
                    BackupResult.Failure(BackupErrorCode.INVALID_VALUE, "reading_days_mask semanal deve estar em 1..127.")
                } else if (plan.cyclePattern != null || plan.cycleAnchorEpochDay != null) {
                    BackupResult.Failure(BackupErrorCode.INVALID_VALUE, "Modo WEEKLY não deve definir campos cíclicos.")
                } else {
                    null
                }
            }
            SCHEDULE_MODE_CYCLIC -> {
                val pattern = plan.cyclePattern
                if (plan.readingDaysMask != 0) {
                    BackupResult.Failure(BackupErrorCode.INVALID_VALUE, "reading_days_mask deve ser 0 no modo CYCLIC.")
                } else if (pattern.isNullOrEmpty() || !pattern.all { it == '0' || it == '1' } || !pattern.contains('1')) {
                    BackupResult.Failure(BackupErrorCode.INVALID_VALUE, "cycle_pattern inválido no modo CYCLIC.")
                } else if (plan.cycleAnchorEpochDay == null) {
                    BackupResult.Failure(BackupErrorCode.INVALID_VALUE, "cycle_anchor_epoch_day é obrigatório no modo CYCLIC.")
                } else {
                    null
                }
            }
            else -> BackupResult.Failure(BackupErrorCode.INVALID_VALUE, "schedule_mode não suportado: '${plan.scheduleMode}'.")
        }
    }

    private fun parseOptionalPlan(entries: Map<String, JsonValue>): BackupResult<BackupPlan?> {
        val value = entries["plan"] ?: return BackupResult.Failure(
            BackupErrorCode.MISSING_FIELD,
            "Campo obrigatório ausente na raiz: 'plan'.",
        )
        if (value is JsonValue.Null) return BackupResult.Success(null)
        val obj = value as? JsonValue.Obj
            ?: return BackupResult.Failure(BackupErrorCode.INVALID_TYPE, "'plan' deve ser objeto ou null.")
        val keyError = checkAllowedKeys(obj.entries.keys, PLAN_KEYS, "plan")
        if (keyError != null) return keyError

        val start = when (val r = requireLong(obj.entries, "start_epoch_day", "plan")) {
            is BackupResult.Success -> r.value
            is BackupResult.Failure -> return r
        }
        val end = when (val r = requireLong(obj.entries, "end_epoch_day", "plan")) {
            is BackupResult.Success -> r.value
            is BackupResult.Failure -> return r
        }
        val mode = when (val r = requireString(obj.entries, "schedule_mode", "plan")) {
            is BackupResult.Success -> r.value
            is BackupResult.Failure -> return r
        }
        val mask = when (val r = requireInt(obj.entries, "reading_days_mask", "plan")) {
            is BackupResult.Success -> r.value
            is BackupResult.Failure -> return r
        }
        val pattern = when (val r = optionalNullableString(obj.entries, "cycle_pattern", "plan")) {
            is BackupResult.Success -> r.value
            is BackupResult.Failure -> return r
        }
        val anchor = when (val r = optionalNullableLong(obj.entries, "cycle_anchor_epoch_day", "plan")) {
            is BackupResult.Success -> r.value
            is BackupResult.Failure -> return r
        }
        val wpm = when (val r = requireInt(obj.entries, "words_per_minute", "plan")) {
            is BackupResult.Success -> r.value
            is BackupResult.Failure -> return r
        }
        val limit = when (val r = requireLong(obj.entries, "daily_word_limit", "plan")) {
            is BackupResult.Success -> r.value
            is BackupResult.Failure -> return r
        }
        val margin = when (val r = requireDouble(obj.entries, "margin_fraction", "plan")) {
            is BackupResult.Success -> r.value
            is BackupResult.Failure -> return r
        }
        val updated = when (val r = requireLong(obj.entries, "updated_at_epoch_millis", "plan")) {
            is BackupResult.Success -> r.value
            is BackupResult.Failure -> return r
        }
        return BackupResult.Success(
            BackupPlan(start, end, mode, mask, pattern, anchor, wpm, limit, margin, updated),
        )
    }

    private fun parseEvents(entries: Map<String, JsonValue>): BackupResult<List<BackupReadingEvent>> {
        val value = entries["reading_events"] ?: return BackupResult.Failure(
            BackupErrorCode.MISSING_FIELD,
            "Campo obrigatório ausente na raiz: 'reading_events'.",
        )
        val arr = value as? JsonValue.Arr
            ?: return BackupResult.Failure(BackupErrorCode.INVALID_TYPE, "'reading_events' deve ser array.")
        if (arr.items.size > MAX_EVENTS) {
            return BackupResult.Failure(BackupErrorCode.PAYLOAD_TOO_LARGE, "reading_events excede $MAX_EVENTS.")
        }
        val result = ArrayList<BackupReadingEvent>(arr.items.size)
        for (item in arr.items) {
            val obj = item as? JsonValue.Obj
                ?: return BackupResult.Failure(BackupErrorCode.INVALID_TYPE, "Cada evento deve ser um objeto JSON.")
            val keyErr = checkAllowedKeys(obj.entries.keys, EVENT_KEYS, "reading_events[]")
            if (keyErr != null) return keyErr
            val first = when (val r = requireInt(obj.entries, "first_ordinal", "reading_events[]")) {
                is BackupResult.Success -> r.value
                is BackupResult.Failure -> return r
            }
            val last = when (val r = requireInt(obj.entries, "last_ordinal", "reading_events[]")) {
                is BackupResult.Success -> r.value
                is BackupResult.Failure -> return r
            }
            val readDay = when (val r = requireLong(obj.entries, "read_epoch_day", "reading_events[]")) {
                is BackupResult.Success -> r.value
                is BackupResult.Failure -> return r
            }
            val recordedAt = when (val r = requireLong(obj.entries, "recorded_at_epoch_millis", "reading_events[]")) {
                is BackupResult.Success -> r.value
                is BackupResult.Failure -> return r
            }
            val reverted = when (val r = requireBoolean(obj.entries, "reverted", "reading_events[]")) {
                is BackupResult.Success -> r.value
                is BackupResult.Failure -> return r
            }
            result += BackupReadingEvent(first, last, readDay, recordedAt, reverted)
        }
        return BackupResult.Success(result)
    }

    private fun parseRanges(entries: Map<String, JsonValue>): BackupResult<List<BackupOrdinalRange>> {
        val value = entries["completed_ranges"] ?: return BackupResult.Failure(
            BackupErrorCode.MISSING_FIELD,
            "Campo obrigatório ausente na raiz: 'completed_ranges'.",
        )
        val arr = value as? JsonValue.Arr
            ?: return BackupResult.Failure(BackupErrorCode.INVALID_TYPE, "'completed_ranges' deve ser array.")
        if (arr.items.size > MAX_RANGES) {
            return BackupResult.Failure(BackupErrorCode.PAYLOAD_TOO_LARGE, "completed_ranges excede $MAX_RANGES.")
        }
        val result = ArrayList<BackupOrdinalRange>(arr.items.size)
        for (item in arr.items) {
            val obj = item as? JsonValue.Obj
                ?: return BackupResult.Failure(BackupErrorCode.INVALID_TYPE, "Cada intervalo deve ser um objeto JSON.")
            val keyErr = checkAllowedKeys(obj.entries.keys, RANGE_KEYS, "completed_ranges[]")
            if (keyErr != null) return keyErr
            val first = when (val r = requireInt(obj.entries, "first_ordinal", "completed_ranges[]")) {
                is BackupResult.Success -> r.value
                is BackupResult.Failure -> return r
            }
            val last = when (val r = requireInt(obj.entries, "last_ordinal", "completed_ranges[]")) {
                is BackupResult.Success -> r.value
                is BackupResult.Failure -> return r
            }
            result += BackupOrdinalRange(first, last)
        }
        return BackupResult.Success(result)
    }

    private fun checkAllowedKeys(actual: Set<String>, allowed: Set<String>, scope: String): BackupResult.Failure? {
        val unknown = actual.firstOrNull { it !in allowed }
        return if (unknown != null) {
            BackupResult.Failure(
                BackupErrorCode.UNKNOWN_FIELD,
                "Campo desconhecido '$unknown' em $scope.",
            )
        } else {
            null
        }
    }

    private fun requireInt(entries: Map<String, JsonValue>, key: String, scope: String): BackupResult<Int> {
        val v = entries[key] ?: return BackupResult.Failure(BackupErrorCode.MISSING_FIELD, "Campo '$key' ausente em $scope.")
        val num = v as? JsonValue.Num
            ?: return BackupResult.Failure(BackupErrorCode.INVALID_TYPE, "Campo '$key' em $scope deve ser inteiro.")
        if (!num.isInteger) {
            return BackupResult.Failure(BackupErrorCode.INVALID_TYPE, "Campo '$key' em $scope deve ser inteiro.")
        }
        val parsed = num.raw.toIntOrNull()
            ?: return BackupResult.Failure(BackupErrorCode.INVALID_VALUE, "Campo '$key' em $scope fora do intervalo Int.")
        return BackupResult.Success(parsed)
    }

    private fun requireLong(entries: Map<String, JsonValue>, key: String, scope: String): BackupResult<Long> {
        val v = entries[key] ?: return BackupResult.Failure(BackupErrorCode.MISSING_FIELD, "Campo '$key' ausente em $scope.")
        val num = v as? JsonValue.Num
            ?: return BackupResult.Failure(BackupErrorCode.INVALID_TYPE, "Campo '$key' em $scope deve ser inteiro longo.")
        if (!num.isInteger) {
            return BackupResult.Failure(BackupErrorCode.INVALID_TYPE, "Campo '$key' em $scope deve ser inteiro.")
        }
        val parsed = num.raw.toLongOrNull()
            ?: return BackupResult.Failure(BackupErrorCode.INVALID_VALUE, "Campo '$key' em $scope fora do intervalo Long.")
        return BackupResult.Success(parsed)
    }

    private fun requireDouble(entries: Map<String, JsonValue>, key: String, scope: String): BackupResult<Double> {
        val v = entries[key] ?: return BackupResult.Failure(BackupErrorCode.MISSING_FIELD, "Campo '$key' ausente em $scope.")
        val num = v as? JsonValue.Num
            ?: return BackupResult.Failure(BackupErrorCode.INVALID_TYPE, "Campo '$key' em $scope deve ser numérico.")
        val parsed = num.raw.toDoubleOrNull()
        if (parsed == null || !parsed.isFinite()) {
            return BackupResult.Failure(BackupErrorCode.INVALID_VALUE, "Campo '$key' em $scope deve ser número finito.")
        }
        return BackupResult.Success(parsed)
    }

    private fun requireBoolean(entries: Map<String, JsonValue>, key: String, scope: String): BackupResult<Boolean> {
        val v = entries[key] ?: return BackupResult.Failure(BackupErrorCode.MISSING_FIELD, "Campo '$key' ausente em $scope.")
        val bool = v as? JsonValue.Bool
            ?: return BackupResult.Failure(BackupErrorCode.INVALID_TYPE, "Campo '$key' em $scope deve ser booleano.")
        return BackupResult.Success(bool.value)
    }

    private fun requireString(entries: Map<String, JsonValue>, key: String, scope: String): BackupResult<String> {
        val v = entries[key] ?: return BackupResult.Failure(BackupErrorCode.MISSING_FIELD, "Campo '$key' ausente em $scope.")
        val str = v as? JsonValue.Str
            ?: return BackupResult.Failure(BackupErrorCode.INVALID_TYPE, "Campo '$key' em $scope deve ser string.")
        return BackupResult.Success(str.value)
    }

    private fun optionalNullableString(entries: Map<String, JsonValue>, key: String, scope: String): BackupResult<String?> {
        val v = entries[key] ?: return BackupResult.Failure(BackupErrorCode.MISSING_FIELD, "Campo '$key' ausente em $scope.")
        return when (v) {
            is JsonValue.Null -> BackupResult.Success(null)
            is JsonValue.Str -> BackupResult.Success(v.value)
            else -> BackupResult.Failure(BackupErrorCode.INVALID_TYPE, "Campo '$key' em $scope deve ser string ou null.")
        }
    }

    private fun optionalNullableLong(entries: Map<String, JsonValue>, key: String, scope: String): BackupResult<Long?> {
        val v = entries[key] ?: return BackupResult.Failure(BackupErrorCode.MISSING_FIELD, "Campo '$key' ausente em $scope.")
        return when (v) {
            is JsonValue.Null -> BackupResult.Success(null)
            is JsonValue.Num -> {
                if (!v.isInteger) {
                    BackupResult.Failure(BackupErrorCode.INVALID_TYPE, "Campo '$key' em $scope deve ser inteiro ou null.")
                } else {
                    val parsed = v.raw.toLongOrNull()
                        ?: return BackupResult.Failure(BackupErrorCode.INVALID_VALUE, "Campo '$key' em $scope fora do intervalo Long.")
                    BackupResult.Success(parsed)
                }
            }
            else -> BackupResult.Failure(BackupErrorCode.INVALID_TYPE, "Campo '$key' em $scope deve ser inteiro ou null.")
        }
    }

    private fun appendPlan(sb: StringBuilder, plan: BackupPlan) {
        sb.append("{\"start_epoch_day\":").append(plan.startEpochDay)
        sb.append(",\"end_epoch_day\":").append(plan.endEpochDay)
        sb.append(",\"schedule_mode\":")
        appendJsonString(sb, plan.scheduleMode)
        sb.append(",\"reading_days_mask\":").append(plan.readingDaysMask)
        sb.append(",\"cycle_pattern\":")
        if (plan.cyclePattern == null) sb.append("null") else appendJsonString(sb, plan.cyclePattern)
        sb.append(",\"cycle_anchor_epoch_day\":")
        if (plan.cycleAnchorEpochDay == null) sb.append("null") else sb.append(plan.cycleAnchorEpochDay)
        sb.append(",\"words_per_minute\":").append(plan.wordsPerMinute)
        sb.append(",\"daily_word_limit\":").append(plan.dailyWordLimit)
        sb.append(",\"margin_fraction\":").append(plan.marginFraction)
        sb.append(",\"updated_at_epoch_millis\":").append(plan.updatedAtEpochMillis)
        sb.append('}')
    }

    private fun appendJsonString(sb: StringBuilder, value: String) {
        sb.append('"')
        for (ch in value) {
            when (ch) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> {
                    if (ch.code < 0x20) {
                        sb.append("\\u")
                        sb.append(ch.code.toString(16).padStart(4, '0'))
                    } else {
                        sb.append(ch)
                    }
                }
            }
        }
        sb.append('"')
    }

    private sealed interface JsonValue {
        data object Null : JsonValue
        data class Bool(val value: Boolean) : JsonValue
        data class Num(val raw: String, val isInteger: Boolean) : JsonValue
        data class Str(val value: String) : JsonValue
        data class Arr(val items: List<JsonValue>) : JsonValue
        data class Obj(val entries: Map<String, JsonValue>) : JsonValue
    }

    private class StrictJsonException(
        val code: BackupErrorCode,
        message: String,
    ) : RuntimeException(message)

    private class StrictJsonParser(private val input: String) {
        private var pos = 0

        fun parseDocument(): JsonValue {
            skipWhitespace()
            val value = parseValue(depth = 0)
            skipWhitespace()
            if (pos != input.length) {
                fail(BackupErrorCode.INVALID_SYNTAX, "Conteúdo inesperado após o término do JSON na posição $pos.")
            }
            return value
        }

        private fun parseValue(depth: Int): JsonValue {
            if (depth > MAX_NESTING_DEPTH) {
                fail(BackupErrorCode.INVALID_SYNTAX, "Profundidade JSON excede o limite de $MAX_NESTING_DEPTH.")
            }
            if (pos >= input.length) fail(BackupErrorCode.INVALID_SYNTAX, "JSON truncado.")
            return when (input[pos]) {
                '{' -> parseObject(depth + 1)
                '[' -> parseArray(depth + 1)
                '"' -> JsonValue.Str(parseString())
                't' -> parseLiteral("true", JsonValue.Bool(true))
                'f' -> parseLiteral("false", JsonValue.Bool(false))
                'n' -> parseLiteral("null", JsonValue.Null)
                '-', in '0'..'9' -> parseNumber()
                else -> fail(BackupErrorCode.INVALID_SYNTAX, "Token JSON inválido na posição $pos.")
            }
        }

        private fun parseObject(depth: Int): JsonValue.Obj {
            pos++ // '{'
            val map = linkedMapOf<String, JsonValue>()
            skipWhitespace()
            if (pos < input.length && input[pos] == '}') {
                pos++
                return JsonValue.Obj(map)
            }
            while (true) {
                skipWhitespace()
                if (pos >= input.length || input[pos] != '"') {
                    fail(BackupErrorCode.INVALID_SYNTAX, "Chave JSON entre aspas esperada na posição $pos.")
                }
                val key = parseString()
                if (map.containsKey(key)) {
                    fail(BackupErrorCode.DUPLICATE_KEY, "Chave JSON duplicada: '$key'.")
                }
                skipWhitespace()
                if (pos >= input.length || input[pos] != ':') {
                    fail(BackupErrorCode.INVALID_SYNTAX, "':' esperado após chave '$key'.")
                }
                pos++
                skipWhitespace()
                map[key] = parseValue(depth)
                skipWhitespace()
                if (pos >= input.length) fail(BackupErrorCode.INVALID_SYNTAX, "Objeto JSON não fechado.")
                when (input[pos]) {
                    ',' -> pos++
                    '}' -> {
                        pos++
                        return JsonValue.Obj(map)
                    }
                    else -> fail(BackupErrorCode.INVALID_SYNTAX, "',' ou '}' esperado na posição $pos.")
                }
            }
        }

        private fun parseArray(depth: Int): JsonValue.Arr {
            pos++ // '['
            val items = mutableListOf<JsonValue>()
            skipWhitespace()
            if (pos < input.length && input[pos] == ']') {
                pos++
                return JsonValue.Arr(items)
            }
            while (true) {
                skipWhitespace()
                items += parseValue(depth)
                skipWhitespace()
                if (pos >= input.length) fail(BackupErrorCode.INVALID_SYNTAX, "Array JSON não fechado.")
                when (input[pos]) {
                    ',' -> pos++
                    ']' -> {
                        pos++
                        return JsonValue.Arr(items)
                    }
                    else -> fail(BackupErrorCode.INVALID_SYNTAX, "',' ou ']' esperado na posição $pos.")
                }
            }
        }

        private fun parseString(): String {
            pos++ // '"'
            val sb = StringBuilder()
            while (pos < input.length) {
                val ch = input[pos++]
                when {
                    ch == '"' -> return sb.toString()
                    ch.code < 0x20 -> fail(BackupErrorCode.INVALID_SYNTAX, "Caractere de controle não escapado em string.")
                    ch == '\\' -> {
                        if (pos >= input.length) fail(BackupErrorCode.INVALID_SYNTAX, "Escape JSON truncado.")
                        when (val esc = input[pos++]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (pos + 4 > input.length) fail(BackupErrorCode.INVALID_SYNTAX, "Escape \\u truncado.")
                                val hex = input.substring(pos, pos + 4)
                                val code = hex.toIntOrNull(16)
                                    ?: fail(BackupErrorCode.INVALID_SYNTAX, "Escape \\u inválido: '\\u$hex'.")
                                pos += 4
                                sb.append(code.toChar())
                            }
                            else -> fail(BackupErrorCode.INVALID_SYNTAX, "Escape JSON inválido: '\\$esc'.")
                        }
                    }
                    else -> sb.append(ch)
                }
            }
            fail(BackupErrorCode.INVALID_SYNTAX, "String JSON não fechada.")
        }

        private fun parseNumber(): JsonValue.Num {
            val start = pos
            if (input[pos] == '-') pos++
            if (pos >= input.length) fail(BackupErrorCode.INVALID_SYNTAX, "Número JSON inválido.")
            if (input[pos] == '0') {
                pos++
            } else if (input[pos] in '1'..'9') {
                while (pos < input.length && input[pos] in '0'..'9') pos++
            } else {
                fail(BackupErrorCode.INVALID_SYNTAX, "Número JSON inválido na posição $pos.")
            }
            var isInteger = true
            if (pos < input.length && input[pos] == '.') {
                isInteger = false
                pos++
                if (pos >= input.length || input[pos] !in '0'..'9') {
                    fail(BackupErrorCode.INVALID_SYNTAX, "Fração JSON inválida na posição $pos.")
                }
                while (pos < input.length && input[pos] in '0'..'9') pos++
            }
            if (pos < input.length && (input[pos] == 'e' || input[pos] == 'E')) {
                isInteger = false
                pos++
                if (pos < input.length && (input[pos] == '+' || input[pos] == '-')) pos++
                if (pos >= input.length || input[pos] !in '0'..'9') {
                    fail(BackupErrorCode.INVALID_SYNTAX, "Expoente JSON inválido na posição $pos.")
                }
                while (pos < input.length && input[pos] in '0'..'9') pos++
            }
            return JsonValue.Num(input.substring(start, pos), isInteger)
        }

        private fun parseLiteral(expected: String, result: JsonValue): JsonValue {
            if (!input.startsWith(expected, pos)) {
                fail(BackupErrorCode.INVALID_SYNTAX, "Literal esperado '$expected' na posição $pos.")
            }
            pos += expected.length
            return result
        }

        private fun skipWhitespace() {
            while (pos < input.length) {
                when (input[pos]) {
                    ' ', '\t', '\n', '\r' -> pos++
                    else -> return
                }
            }
        }

        private fun fail(code: BackupErrorCode, message: String): Nothing {
            throw StrictJsonException(code, message)
        }
    }
}
