package com.trevornk.ramblr

import com.yeshua.rhemacadence.keyboard.WritingSuggestionCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WritingReviewJsonParserTest {

    @Test
    fun `parses valid JSON array with exact offsets, category normalization, sorting, and deterministic IDs`() {
        val source = "I has a teh great idea for tomorrow."
        val raw = """
            [
              {"original": "teh", "replacement": "the", "category": "SPELLING", "reason": "Fix typo"},
              {"original": "has", "replacement": "have", "category": "GRAMMAR", "reason": "Subject-verb agreement", "startOffset": 2}
            ]
        """.trimIndent()

        val result = WritingReviewJsonParser.parse(source, raw) as WritingReviewParseResult.Parsed
        assertEquals(2, result.suggestions.size)

        val first = result.suggestions[0]
        assertEquals("s_0_2_5", first.id)
        assertEquals(2, first.startOffset)
        assertEquals(5, first.endOffset)
        assertEquals("has", first.originalText)
        assertEquals("have", first.replacementText)
        assertEquals(WritingSuggestionCategory.CORRECTNESS, first.category)
        assertEquals("Subject-verb agreement", first.reason)

        val second = result.suggestions[1]
        assertEquals("s_1_8_11", second.id)
        assertEquals(8, second.startOffset)
        assertEquals(11, second.endOffset)
        assertEquals("teh", second.originalText)
        assertEquals("the", second.replacementText)
        assertEquals(WritingSuggestionCategory.CORRECTNESS, second.category)
    }

    @Test
    fun `strips markdown fences and supports wrapped suggestions, edits, and issues objects`() {
        val source = "Please send teh report, soon."
        val fenced = """
            ```json
            {"suggestions":[{"originalText":"teh","replacementText":"the","category":"typo","reason":"Fix spelling"}]}
            ```
        """.trimIndent()
        val parsed1 = WritingReviewJsonParser.parse(source, fenced) as WritingReviewParseResult.Parsed
        assertEquals(1, parsed1.suggestions.size)
        assertEquals("the", parsed1.suggestions[0].replacementText)

        val wrappedEdits = """{"edits":[{"original":"report,","suggestion":"report","category":"punctuation","reason":"Remove extra comma"}]}"""
        val parsed2 = WritingReviewJsonParser.parse(source, wrappedEdits) as WritingReviewParseResult.Parsed
        assertEquals(1, parsed2.suggestions.size)
        assertEquals(WritingSuggestionCategory.PUNCTUATION, parsed2.suggestions[0].category)

        val wrappedIssues = """{"issues":[{"original":"Please send","replacement":"Could you please send","category":"politeness","reason":"Softer tone"}]}"""
        val parsed3 = WritingReviewJsonParser.parse(source, wrappedIssues) as WritingReviewParseResult.Parsed
        assertEquals(1, parsed3.suggestions.size)
        assertEquals(WritingSuggestionCategory.TONE, parsed3.suggestions[0].category)
    }

    @Test
    fun `empty array parses as empty suggestions while plain prose and malformed JSON return InvalidFormat`() {
        val empty = WritingReviewJsonParser.parse("Looks great already.", "[]")
        assertTrue(empty is WritingReviewParseResult.Parsed)
        assertTrue((empty as WritingReviewParseResult.Parsed).suggestions.isEmpty())

        assertEquals(
            WritingReviewParseResult.InvalidFormat,
            WritingReviewJsonParser.parse("Hello world", "Your sentence looks great! No changes needed."),
        )
        assertEquals(
            WritingReviewParseResult.InvalidFormat,
            WritingReviewJsonParser.parse("Hello world", "{not valid json"),
        )
        assertEquals(
            WritingReviewParseResult.InvalidFormat,
            WritingReviewJsonParser.parse("Hello world", "   "),
        )
    }

    @Test
    fun `filters blank, no-op, missing, overlapping, and out-of-bounds entries`() {
        val source = "We went to the store yesterday."
        val raw = """
            [
              {"original": "", "replacement": "x", "category": "CLARITY", "reason": "blank original"},
              {"original": "went", "replacement": "   ", "category": "CLARITY", "reason": "blank replacement"},
              {"original": "store", "replacement": "store", "category": "CLARITY", "reason": "no-op"},
              {"original": "nonexistent", "replacement": "real", "category": "CLARITY", "reason": "not in source"},
              {"original": "went to the", "replacement": "visited the", "category": "CLARITY", "reason": "More concise"},
              {"original": "to the store", "replacement": "at the shop", "category": "CLARITY", "reason": "Overlaps previous"},
              {"original": "yesterday", "replacement": "last night", "category": "WORDING", "reason": "Clearer timing", "startOffset": 999}
            ]
        """.trimIndent()

        val result = WritingReviewJsonParser.parse(source, raw) as WritingReviewParseResult.Parsed
        assertEquals(2, result.suggestions.size)
        assertEquals("went to the", result.suggestions[0].originalText)
        assertEquals("yesterday", result.suggestions[1].originalText)
        assertEquals(WritingSuggestionCategory.CLARITY, result.suggestions[1].category)
    }

    @Test
    fun `enforces whole-word preference so is never matches inside this, and discards ambiguous duplicates without nearby startOffset`() {
        // "is" must NOT match inside "this"
        val noStandalone = WritingReviewJsonParser.parse(
            sourceText = "this looks fine to me",
            rawResponse = """[{"original":"is","replacement":"was","category":"GRAMMAR","reason":"Tense"}]""",
        ) as WritingReviewParseResult.Parsed
        assertTrue(noStandalone.suggestions.isEmpty())

        // "is" matches ONLY the standalone word in "this is fine"
        val standalone = WritingReviewJsonParser.parse(
            sourceText = "this is fine",
            rawResponse = """[{"original":"is","replacement":"was","category":"GRAMMAR","reason":"Tense"}]""",
        ) as WritingReviewParseResult.Parsed
        assertEquals(1, standalone.suggestions.size)
        assertEquals(5, standalone.suggestions[0].startOffset)
        assertEquals(7, standalone.suggestions[0].endOffset)

        // Duplicate word WITHOUT startOffset -> ambiguous -> discarded
        val ambiguous = WritingReviewJsonParser.parse(
            sourceText = "the cat saw the dog",
            rawResponse = """[{"original":"the","replacement":"a","category":"CLARITY","reason":"Article"}]""",
        ) as WritingReviewParseResult.Parsed
        assertTrue(ambiguous.suggestions.isEmpty())

        // Duplicate word WITH startOffset within +/- 4 chars -> uniquely grounded to second occurrence (index 12)
        val disambiguated = WritingReviewJsonParser.parse(
            sourceText = "the cat saw the dog",
            rawResponse = """[{"original":"the","replacement":"a","category":"CLARITY","reason":"Article","startOffset":14}]""",
        ) as WritingReviewParseResult.Parsed
        assertEquals(1, disambiguated.suggestions.size)
        assertEquals(12, disambiguated.suggestions[0].startOffset)
        assertEquals(15, disambiguated.suggestions[0].endOffset)
    }

    @Test
    fun `truncates long reasons to MAX_REASON_CHARS and caps total suggestions to MAX_SUGGESTIONS`() {
        val source = "w1 w2 w3 w4 w5 w6 w7 w8 w9 w10"
        val longReason = "This explanation is deliberately far longer than eighty characters so the parser truncates it cleanly with an ellipsis."
        val items = (1..10).joinToString(",") { n ->
            """{"original":"w$n","replacement":"word$n","category":"UNKNOWN_CAT","reason":"$longReason"}"""
        }
        val result = WritingReviewJsonParser.parse(source, "[$items]") as WritingReviewParseResult.Parsed
        assertEquals(WritingReviewJsonParser.MAX_SUGGESTIONS, result.suggestions.size)
        for (s in result.suggestions) {
            assertEquals(WritingSuggestionCategory.CLARITY, s.category)
            assertTrue("Reason must be <= ${WritingReviewJsonParser.MAX_REASON_CHARS} chars", s.reason.length <= WritingReviewJsonParser.MAX_REASON_CHARS)
            assertTrue("Truncated reason must end with ellipsis", s.reason.endsWith("…"))
        }
    }
}
