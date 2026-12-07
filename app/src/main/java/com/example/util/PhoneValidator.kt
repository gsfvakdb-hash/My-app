package com.example.util

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

data class InvalidPhonePreview(
    val rawValue: String,
    val reasonCode: String,
)

data class PhoneParsePreview(
    val validNumbers: List<String>,
    val duplicateCount: Int,
    val invalidEntries: List<InvalidPhonePreview>,
    val totalTokens: Int,
)

/**
 * Mirrors backend phone_utils.py normalization so users receive instant accurate feedback
 * before submitting a job to the FastAPI server (which remains authoritative).
 */
object PhoneValidator {
    private val splitRegex = Regex("[\\r\\n,;|\\t]+")
    private val nonDigitRegex = Regex("\\D+")

    fun normalizeToken(raw: String): Pair<String?, String?> {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null to null
        if (trimmed.startsWith("=") || trimmed.startsWith("@")) return null to "invalid_characters"
        if (!trimmed.any { it.isDigit() }) return null to "no_digits"

        var digits = nonDigitRegex.replace(trimmed, "")
        if (digits.startsWith("00")) {
            digits = digits.substring(2)
        }
        return when {
            digits.length < 7 -> null to "too_short_min_7_digits"
            digits.length > 15 -> null to "too_long_max_15_digits"
            digits.startsWith("0") -> null to "missing_country_code"
            else -> "+$digits" to null
        }
    }

    fun parseText(rawText: String): PhoneParsePreview {
        val tokens = splitRegex.split(rawText)
        val seen = LinkedHashSet<String>()
        val valid = mutableListOf<String>()
        val invalid = mutableListOf<InvalidPhonePreview>()
        var duplicates = 0
        var total = 0

        for (token in tokens) {
            val trimmed = token.trim()
            if (trimmed.isEmpty()) continue
            total++
            val (normalized, error) = normalizeToken(trimmed)
            if (error != null) {
                invalid.add(InvalidPhonePreview(trimmed.take(48), error))
            } else if (normalized != null) {
                if (!seen.add(normalized)) {
                    duplicates++
                } else {
                    valid.add(normalized)
                }
            }
        }
        return PhoneParsePreview(
            validNumbers = valid,
            duplicateCount = duplicates,
            invalidEntries = invalid,
            totalTokens = total,
        )
    }

    fun isValidServerUrl(input: String, allowLocalHttp: Boolean): Boolean {
        val trimmed = input.trim().trimEnd('/')
        if (trimmed.startsWith("https://") && trimmed.length > "https://a.b".length) {
            return !trimmed.contains(" ")
        }
        if (allowLocalHttp && (
                trimmed.startsWith("http://10.0.2.2") ||
                    trimmed.startsWith("http://127.0.0.1") ||
                    trimmed.startsWith("http://localhost")
                )
        ) {
            return !trimmed.contains(" ")
        }
        return false
    }
}

object DhakaTimeFormatter {
    private val dhakaZone = ZoneId.of("Asia/Dhaka")
    private val dateTimeFmt = DateTimeFormatter.ofPattern("dd MMM yyyy, hh:mm a", Locale.ENGLISH)
    private val dateOnlyFmt = DateTimeFormatter.ofPattern("dd MMM yyyy", Locale.ENGLISH)
    private val fileStampFmt = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss", Locale.ENGLISH)

    fun formatIsoToDhaka(isoUtc: String?): String {
        if (isoUtc.isNullOrBlank()) return "—"
        return try {
            val instant = Instant.parse(normalizeIso(isoUtc))
            dateTimeFmt.format(instant.atZone(dhakaZone)) + " (BDT)"
        } catch (_: Exception) {
            isoUtc.take(16).replace("T", " ")
        }
    }

    fun formatIsoDateOnly(isoUtc: String?): String {
        if (isoUtc.isNullOrBlank()) return "—"
        return try {
            val instant = Instant.parse(normalizeIso(isoUtc))
            dateOnlyFmt.format(instant.atZone(dhakaZone))
        } catch (_: Exception) {
            isoUtc.take(10)
        }
    }

    fun formatEpochMsToDhaka(epochMs: Long): String {
        return try {
            dateTimeFmt.format(Instant.ofEpochMilli(epochMs).atZone(dhakaZone)) + " (BDT)"
        } catch (_: Exception) {
            "—"
        }
    }

    fun exportTimestamp(): String {
        return fileStampFmt.format(Instant.now().atZone(dhakaZone))
    }

    private fun normalizeIso(raw: String): String {
        val s = raw.trim()
        return if (s.endsWith("Z") || s.contains("+") || s.lastIndexOf("-") > 10) s else "${s}Z"
    }
}
