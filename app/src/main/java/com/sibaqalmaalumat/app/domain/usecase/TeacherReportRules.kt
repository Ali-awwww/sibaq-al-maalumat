package com.sibaqalmaalumat.app.domain.usecase

/**
 * Teacher session report (v1.0.3): after a live session the teacher sees
 * each student's score and each question's correct rate, and can share
 * the report as text or image. Pure aggregation over the answers the
 * session already collected — no new data, no server change.
 */
object TeacherReportRules {

    /**
     * [studentId] is the stable identity (UUID generated at join);
     * [name] is display-only — two students may share a name and must
     * never merge. Null/blank = legacy answer from before ids existed.
     */
    data class Answer(
        val name: String,
        val questionId: Int,
        val correct: Boolean,
        val studentId: String? = null,
    )

    data class StudentScore(
        val name: String,
        val correct: Int,
        val answered: Int,
        val studentId: String? = null,
    ) {
        val percent: Int get() =
            if (answered <= 0) 0 else (correct.coerceIn(0, answered) * 100 / answered)
    }

    data class QuestionRate(
        val questionId: Int,
        val correct: Int,
        val answered: Int,
    ) {
        val percent: Int get() =
            if (answered <= 0) 0 else (correct.coerceIn(0, answered) * 100 / answered)
    }

    data class Report(
        val students: List<StudentScore>,
        val questions: List<QuestionRate>,
    ) {
        val isEmpty: Boolean get() = students.isEmpty()
    }

    /**
     * One answer per student per question counts: a student who taps
     * twice on the same question keeps only the first answer, so the
     * report cannot be inflated by repeated taps.
     */
    fun build(answers: List<Answer>): Report {
        // Identity = stable studentId; legacy answers without one fall
        // back to the name (known limit: same-name legacy answers still
        // merge, exactly as before ids existed).
        fun identityKey(a: Answer): String =
            a.studentId?.trim()?.takeIf { it.isNotEmpty() } ?: "legacy:${a.name}"
        val deduped = answers
            .map { it.copy(name = it.name.trim()) }
            .filter { it.name.isNotEmpty() }
            .distinctBy { identityKey(it) to it.questionId }
        val students = deduped.groupBy { identityKey(it) }
            .map { (_, list) ->
                StudentScore(
                    name = list.first().name,
                    correct = list.count { it.correct },
                    answered = list.size,
                    studentId = list.first().studentId?.trim()?.takeIf { it.isNotEmpty() },
                )
            }
            .sortedWith(
                compareByDescending<StudentScore> { it.correct }
                    .thenBy { it.name }
                    .thenBy { it.studentId ?: "" },
            )
        val questions = deduped.groupBy { it.questionId }
            .map { (qid, list) ->
                QuestionRate(qid, list.count { it.correct }, list.size)
            }
            .sortedBy { it.questionId }
        return Report(students, questions)
    }

    /** Plain-text report for the share sheet; [questionText] labels questions. */
    fun toText(report: Report, questionText: (Int) -> String?): String {
        val sb = StringBuilder()
        sb.appendLine("📋 تقرير جلسة المعلم — سباق المعلومات")
        sb.appendLine()
        sb.appendLine("نتائج الطلاب:")
        if (report.students.isEmpty()) {
            sb.appendLine("لا إجابات في هذه الجلسة.")
        } else {
            report.students.forEachIndexed { i, s ->
                sb.appendLine("${i + 1}. ${s.name}: ${s.correct} من ${s.answered} (${s.percent}%)")
            }
        }
        if (report.questions.isNotEmpty()) {
            sb.appendLine()
            sb.appendLine("نسبة الإجابة الصحيحة لكل سؤال:")
            report.questions.forEach { q ->
                val label = questionText(q.questionId)?.take(60) ?: "سؤال ${q.questionId}"
                sb.appendLine("• $label — ${q.correct} من ${q.answered} (${q.percent}%)")
            }
        }
        return sb.toString().trimEnd()
    }
}
