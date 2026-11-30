package com.example.myapplication.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MedicalQueryNormalizerTest {
    @Test
    fun dotted_acronyms_and_capitalization_normalize_identically() {
        assertEquals("dka", MedicalQueryNormalizer.normalize("DKA"))
        assertEquals("dka", MedicalQueryNormalizer.normalize("D.K.A."))
        assertEquals("dka", MedicalQueryNormalizer.normalize("d.k.a"))
    }

    @Test
    fun normalization_is_unicode_aware_and_removes_diacritics() {
        assertEquals("meniere disease", MedicalQueryNormalizer.normalize("Ménière disease"))
        assertEquals("肺炎", MedicalQueryNormalizer.normalize("肺炎"))
    }

    @Test
    fun normalized_queries_keep_phone_work_strictly_bounded() {
        val query = (1..40).joinToString(" ") { "term${it}" + "x".repeat(80) }

        val normalized = MedicalQueryNormalizer().normalized(query)

        assertTrue(normalized.tokens.isNotEmpty())
        assertTrue(normalized.tokens.size <= 12)
        assertTrue(normalized.tokens.all { it.length <= 48 })
        assertTrue(normalized.original.length <= 512)
    }

    @Test
    fun query_and_token_bounds_never_split_unicode_code_points() {
        val supplementaryLetter = String(Character.toChars(0x10400))
        val query = "a".repeat(511) + supplementaryLetter + "tail"
        val token = supplementaryLetter.repeat(60)

        val boundedQuery = MedicalQueryNormalizer().normalized(query)
        val boundedToken = MedicalQueryNormalizer().normalized(token).tokens.single()

        assertEquals(512, boundedQuery.original.codePointCount(0, boundedQuery.original.length))
        assertTrue(boundedQuery.original.last().isLowSurrogate())
        assertEquals(48, boundedToken.codePointCount(0, boundedToken.length))
        assertTrue(boundedToken.last().isLowSurrogate())
    }

    @Test
    fun raw_prefix_traversal_stops_at_the_code_point_budget() {
        val supplementaryLetter = String(Character.toChars(0x10400))
        val huge = supplementaryLetter.repeat(100_000)

        val bounded = boundedCodePointPrefix(huge, 512)

        assertEquals(512, bounded.codePoints)
        assertEquals(1_024, bounded.consumedCodeUnits)
        assertEquals(512, bounded.value.codePointCount(0, bounded.value.length))
    }

    @Test
    fun correction_lexicon_is_bounded_by_token_count_and_token_code_points() {
        val supplementaryLetter = String(Character.toChars(0x10400))
        val oversizedToken = supplementaryLetter.repeat(60)
        val normalizer = MedicalQueryNormalizer(
            lexicon = listOf(oversizedToken) + (1..5_000).map { "term$it" },
        )

        assertEquals(4_096, normalizer.loadedLexiconTokens.size)
        assertTrue(normalizer.loadedLexiconTokens.all {
            it.codePointCount(0, it.length) <= 48
        })
    }

    @Test
    fun correction_lexicon_bounds_input_terms_even_when_they_normalize_empty() {
        var reads = 0
        val unboundedEmptyTerms = object : AbstractCollection<String>() {
            override val size: Int = Int.MAX_VALUE

            override fun iterator(): Iterator<String> = object : Iterator<String> {
                override fun hasNext(): Boolean = true

                override fun next(): String {
                    check(reads < 4_096) { "Lexicon read beyond its raw input budget" }
                    reads += 1
                    return "---"
                }
            }
        }

        MedicalQueryNormalizer(lexicon = unboundedEmptyTerms)

        assertEquals(4_096, reads)
    }

    @Test
    fun correction_lexicon_truncates_each_raw_term_before_normalizing() {
        val supplementaryLetter = String(Character.toChars(0x10400))
        val oversizedRawTerm = supplementaryLetter.repeat(512) + " pneumonia"

        val normalizer = MedicalQueryNormalizer(lexicon = listOf(oversizedRawTerm))

        assertTrue("pneumonia" !in normalizer.loadedLexiconTokens)
        assertTrue(normalizer.loadedLexiconTokens.all {
            it.codePointCount(0, it.length) <= 48
        })
    }

    @Test
    fun abbreviation_expansion_is_visible_and_penalized() {
        val normalizer = MedicalQueryNormalizer(
            abbreviations = mapOf("mi" to listOf("Myocardial infarction")),
        )

        val variants = normalizer.variants("M.I.")

        assertTrue(
            variants.any {
                it.text == "Myocardial infarction" &&
                    it.kind == QueryVariantKind.ABBREVIATION &&
                    it.penalty > 0.0
            },
        )
    }

    @Test
    fun one_edit_misspelling_returns_a_visible_correction() {
        val correction = MedicalQueryNormalizer(lexicon = setOf("pneumonia")).correction("pnemonia")

        assertEquals(SearchCorrection("pnemonia", "pneumonia"), correction)
    }

    @Test
    fun distant_short_numeric_and_known_terms_are_not_corrected() {
        val normalizer = MedicalQueryNormalizer(
            abbreviations = mapOf("dka" to listOf("diabetic ketoacidosis")),
            lexicon = setOf("pneumonia", "100mg"),
        )

        assertNull(normalizer.correction("pancreatitis"))
        assertNull(normalizer.correction("DKA"))
        assertNull(normalizer.correction("10mg"))
        assertNull(normalizer.correction("pneumonia"))
    }

    @Test
    fun supplementary_unicode_digits_are_never_spelling_corrected() {
        val supplementaryDigit = String(Character.toChars(0x104A0))
        val normalizer = MedicalQueryNormalizer(lexicon = listOf("abcdefgh"))

        val correction = normalizer.correction("abcdefg$supplementaryDigit")

        assertNull(correction)
    }

    @Test
    fun spelling_variants_are_deterministic_bounded_and_change_only_one_token() {
        val normalizer = MedicalQueryNormalizer(
            lexicon = listOf(
                "pneumonia",
                "pneumonias",
                "pneumonic",
                "pneumoniae",
                "embolism",
                "embolisms",
                "empyema",
            ),
        )

        val first = normalizer.variants("pnemonia emoblism")
        val second = normalizer.variants("pnemonia emoblism")

        assertEquals(first, second)
        assertTrue(first.size <= 5)
        assertTrue(first.all { variant ->
            variant.text.split(' ').zip(listOf("pnemonia", "emoblism")).count { (a, b) -> a != b } == 1
        })
    }

    @Test
    fun spelling_distance_thresholds_count_unicode_code_points() {
        val originalLetter = String(Character.toChars(0x10400))
        val replacementOne = String(Character.toChars(0x10401))
        val replacementTwo = String(Character.toChars(0x10402))
        val query = originalLetter.repeat(7)
        val twoEditsAway = replacementOne + replacementTwo + originalLetter.repeat(5)

        val correction = MedicalQueryNormalizer(lexicon = listOf(twoEditsAway)).correction(query)

        assertNull(correction)
    }
}
