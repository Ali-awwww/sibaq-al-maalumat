package com.sibaqalmaalumat.app

import com.sibaqalmaalumat.app.domain.usecase.TeacherReportRules
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Konan defect 2026-12-16: two students with the same display name merged
 * into one row in the teacher report (and the second student's answers were
 * dropped as duplicates) because the name was used as the identity.
 * Identity is now the stable studentId; the name is display-only.
 */
class KonanSameName20261216Test {

    @Test fun twoStudentsSameNameStaySeparate() {
        val r = TeacherReportRules.build(
            listOf(
                // أحمد الأول: كلاهما صحيح
                TeacherReportRules.Answer("أحمد", 1, true, studentId = "id-aaa"),
                TeacherReportRules.Answer("أحمد", 2, true, studentId = "id-aaa"),
                // أحمد الثاني: كلاهما خطأ — لا تُحذف إجاباته كتكرار
                TeacherReportRules.Answer("أحمد", 1, false, studentId = "id-bbb"),
                TeacherReportRules.Answer("أحمد", 2, false, studentId = "id-bbb"),
            ),
        )
        assertEquals(2, r.students.size)
        assertEquals(listOf("أحمد", "أحمد"), r.students.map { it.name })
        val first = r.students.first { it.studentId == "id-aaa" }
        val second = r.students.first { it.studentId == "id-bbb" }
        assertEquals(2, first.correct)
        assertEquals(2, first.answered)
        assertEquals(100, first.percent)
        assertEquals(0, second.correct)
        assertEquals(2, second.answered)
        assertEquals(0, second.percent)
        // نسب الأسئلة تحسب إجابتيهما معاً: 1 من 2 في كل سؤال
        assertEquals(2, r.questions.size)
        r.questions.forEach { q ->
            assertEquals(2, q.answered)
            assertEquals(1, q.correct)
            assertEquals(50, q.percent)
        }
    }

    @Test fun sameStudentReansweringCountsFirstOnly() {
        val r = TeacherReportRules.build(
            listOf(
                TeacherReportRules.Answer("أحمد", 1, false, studentId = "id-aaa"),
                TeacherReportRules.Answer("أحمد", 1, true, studentId = "id-aaa"),
            ),
        )
        assertEquals(1, r.students.size)
        assertEquals(1, r.students[0].answered)
        assertEquals(0, r.students[0].correct) // الأولى تُحتسب
        assertEquals(1, r.questions[0].answered)
    }

    @Test fun legacyAnswersWithoutIdGroupByName() {
        // إجابات قديمة قبل المعرف: تتجمع بالاسم كما قبل، دون انهيار
        val r = TeacherReportRules.build(
            listOf(
                TeacherReportRules.Answer("أحمد", 1, true),
                TeacherReportRules.Answer("أحمد", 2, false),
                TeacherReportRules.Answer("أحمد", 1, false, studentId = ""),
                TeacherReportRules.Answer("سارة", 1, true, studentId = null),
            ),
        )
        assertEquals(2, r.students.size)
        val ahmad = r.students.first { it.name == "أحمد" }
        assertEquals(2, ahmad.answered)
        assertEquals(1, ahmad.correct)
        assertEquals(null, ahmad.studentId)
    }

    @Test fun legacyAndIdentifiedSameNameStaySeparate() {
        val r = TeacherReportRules.build(
            listOf(
                TeacherReportRules.Answer("أحمد", 1, true),
                TeacherReportRules.Answer("أحمد", 1, false, studentId = "id-aaa"),
            ),
        )
        assertEquals(2, r.students.size)
        assertEquals(2, r.questions[0].answered)
    }
}
