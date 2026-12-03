package com.example.myapplication.data

import org.junit.Assert.assertEquals
import org.junit.Test

class QbankAnswerTextTest {
    @Test fun strips_leaked_marker_without_space() {
        assertEquals("Pedicle", stripImportedAnswerMarker("+Pedicle"))
    }

    @Test fun strips_leaked_marker_and_its_space() {
        assertEquals(
            "Transvertical fracture of femur requiring internal fixation",
            stripImportedAnswerMarker("+ Transvertical fracture of femur requiring internal fixation")
        )
        assertEquals("Claustrophobia", stripImportedAnswerMarker("  + Claustrophobia"))
    }

    @Test fun keeps_signed_numbers() {
        assertEquals("+5", stripImportedAnswerMarker("+5"))
        assertEquals("+3.5", stripImportedAnswerMarker("+3.5"))
    }

    @Test fun keeps_encrypted_cells() {
        val v2 = "v2:AgECAwQFBgcICQoLDA0ODw=="
        assertEquals(v2, stripImportedAnswerMarker(v2))
        val legacy = "+AECAwQFBgcICQoLDA0ODw=="
        assertEquals(legacy, stripImportedAnswerMarker(legacy))
    }

    @Test fun keeps_plain_and_html_answers() {
        assertEquals("Pedicle", stripImportedAnswerMarker("Pedicle"))
        // HTML has already been classified as markup before this helper runs.
        assertEquals("<p>+Pedicle</p>", stripImportedAnswerMarker("<p>+Pedicle</p>"))
    }

    @Test fun keeps_positive_shorthand_but_not_words_starting_with_ve() {
        assertEquals("+ve", stripImportedAnswerMarker("+ve"))
        assertEquals(
            "+ve urine dipstick shows nitrites",
            stripImportedAnswerMarker("+ve urine dipstick shows nitrites")
        )
        assertEquals("+ve.", stripImportedAnswerMarker("+ve."))
        assertEquals("vesical calculus", stripImportedAnswerMarker("+vesical calculus"))
    }

    @Test fun keeps_plus_minus_and_lone_plus() {
        assertEquals("+/-", stripImportedAnswerMarker("+/-"))
        assertEquals("+", stripImportedAnswerMarker("+"))
        assertEquals("+   ", stripImportedAnswerMarker("+   "))
        assertEquals("", stripImportedAnswerMarker(""))
    }

    @Test fun strips_before_any_unicode_letter() {
        assertEquals("CT", stripImportedAnswerMarker("+CT"))
        assertEquals("Épanchement pleural", stripImportedAnswerMarker("+Épanchement pleural"))
    }
}
