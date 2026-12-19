package com.sibaqalmaalumat.app

import com.sibaqalmaalumat.app.domain.usecase.TeacherRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Konan defect 2026-12-19 (at 4c89e9c6d6): the teacher question search
 * matched literally (`questionText.contains(search)`), so searching
 * «القران» / «الاسلام» / «مكه» without hamza/ta-marbuta returned zero
 * results despite matching questions in the bank.
 *
 * Fix: TeacherRules.matchesQuestionSearch normalizes both sides
 * (diacritics stripped; أ/إ/آ → ا, ة → ه, ى → ي) before matching.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class KonanTeacherSearchNormalize20261219Test {

    @Test
    fun `search without hamza finds hamza question`() {
        assertTrue(
            TeacherRules.matchesQuestionSearch("ما أول سورة نزلت في القرآن الكريم؟", "القران"),
        )
        assertTrue(
            TeacherRules.matchesQuestionSearch("من أول من أسلم من الرجال في الإسلام؟", "الاسلام"),
        )
    }

    @Test
    fun `search with ha finds ta marbuta and vice versa`() {
        assertTrue(TeacherRules.matchesQuestionSearch("أين تقع مكة المكرمة؟", "مكه"))
        assertTrue(TeacherRules.matchesQuestionSearch("أين تقع مكه المكرمه؟", "مكة"))
    }

    @Test
    fun `diacritics and alef maksura are normalized on both sides`() {
        assertTrue(TeacherRules.matchesQuestionSearch("مَا اسْمُ النَّبِيِّ مُوسَى؟", "موسي"))
        assertTrue(TeacherRules.matchesQuestionSearch("ما اسم النبي موسى؟", "مُوسَى"))
        assertEquals("القران", TeacherRules.normalizeArabicSearch("الْقُرْآن"))
    }

    @Test
    fun `blank search matches and unrelated search does not`() {
        assertTrue(TeacherRules.matchesQuestionSearch("أي سؤال", ""))
        assertTrue(TeacherRules.matchesQuestionSearch("أي سؤال", "  "))
        assertFalse(TeacherRules.matchesQuestionSearch("ما أول سورة في القرآن؟", "الصلاة"))
    }
}
