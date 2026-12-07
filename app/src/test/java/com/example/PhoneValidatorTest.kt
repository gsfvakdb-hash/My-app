package com.example

import com.example.util.DhakaTimeFormatter
import com.example.util.PhoneValidator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneValidatorTest {

    @Test
    fun normalizeAndDeduplicateInternationalNumbers() {
        val raw = """
            +880 1712-345678
            00880 (1712) 345678
            8801811223344
            +1 (415) 555-2671
            01712345678
            12345
            =HYPERLINK("bad")
            header_text
        """.trimIndent()

        val preview = PhoneValidator.parseText(raw)
        assertEquals(
            listOf("+8801712345678", "+8801811223344", "+14155552671"),
            preview.validNumbers,
        )
        assertEquals(1, preview.duplicateCount)
        assertEquals(4, preview.invalidEntries.size)
        assertEquals("missing_country_code", preview.invalidEntries[0].reasonCode)
        assertEquals("too_short_min_7_digits", preview.invalidEntries[1].reasonCode)
        assertEquals("invalid_characters", preview.invalidEntries[2].reasonCode)
        assertEquals("no_digits", preview.invalidEntries[3].reasonCode)
    }

    @Test
    fun rejectTooLongNumbers() {
        val (normalized, error) = PhoneValidator.normalizeToken("+1234567890123456")
        assertNull(normalized)
        assertEquals("too_long_max_15_digits", error)
    }

    @Test
    fun enforceHttpsServerUrlInRelease() {
        assertTrue(PhoneValidator.isValidServerUrl("https://my-api.up.railway.app", allowLocalHttp = false))
        assertFalse(PhoneValidator.isValidServerUrl("http://my-api.up.railway.app", allowLocalHttp = false))
        assertFalse(PhoneValidator.isValidServerUrl("http://10.0.2.2:8000", allowLocalHttp = false))
        assertTrue(PhoneValidator.isValidServerUrl("http://10.0.2.2:8000", allowLocalHttp = true))
        assertFalse(PhoneValidator.isValidServerUrl("https://bad url.com", allowLocalHttp = true))
    }

    @Test
    fun formatsUtcTimestampInAsiaDhaka() {
        // 2026-12-06T18:30:00Z -> 2026-12-07 12:30 AM (BDT)
        val formatted = DhakaTimeFormatter.formatIsoToDhaka("2026-12-06T18:30:00Z")
        assertTrue(formatted.contains("07 Dec 2026"))
        assertTrue(formatted.contains("BDT"))
    }
}
