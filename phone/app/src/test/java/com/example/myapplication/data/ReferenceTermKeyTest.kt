package com.example.myapplication.data

import org.junit.Assert.assertEquals
import org.junit.Test

class ReferenceTermKeyTest {
    @Test fun key_is_lowercase_and_trimmed() {
        assertEquals("glasgow coma scale", referenceTermKey("Glasgow Coma Scale"))
        assertEquals("sepsis", referenceTermKey("  Sepsis  "))
    }

    @Test fun punctuation_and_hyphens_fold_to_single_spaces() {
        assertEquals("covid 19", referenceTermKey("COVID-19"))
        assertEquals("legionnaires disease", referenceTermKey("Legionnaires' disease"))
        assertEquals("a a gradient", referenceTermKey("A-a gradient"))
        assertEquals("na", referenceTermKey("Na+"))
    }

    @Test fun keys_are_stable_for_candidates_from_plain_text() {
        // candidateReferenceTerms lowercases ASCII words; these are the shapes it produces.
        assertEquals("myocardial infarction", referenceTermKey("myocardial infarction"))
        assertEquals("women s health", referenceTermKey("women's health"))
        assertEquals("", referenceTermKey("---"))
    }
}
