package co.edu.univalle.notia.features.coordinator

import co.edu.univalle.notia.features.teacher.ActivityStatus
import co.edu.univalle.notia.features.teacher.EnrolledStudent
import co.edu.univalle.notia.features.teacher.GradeActivity
import co.edu.univalle.notia.features.teacher.TeacherSubject
import co.edu.univalle.notia.features.teacher.TeacherSubjectWorkspace
import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CoordinatorReportsTest {
    @Test
    fun report_averages_published_grades_and_counts_final_passes_and_fails() {
        val report = buildCoordinatorSubjectReport(
            TeacherSubjectWorkspace(
                subject = TeacherSubject("subject", "Matemáticas", "Organización", "2026-II"),
                students = listOf(
                    EnrolledStudent("s1", "Ana", "1"),
                    EnrolledStudent("s2", "Luis", "2"),
                    EnrolledStudent("s3", "Eva", "3"),
                ),
                activities = listOf(
                    GradeActivity("a1", "Actividad 1", 50, ActivityStatus.PUBLISHED),
                    GradeActivity("a2", "Actividad 2", 50, ActivityStatus.PUBLISHED),
                    GradeActivity("draft", "Borrador", 1, ActivityStatus.DRAFT),
                ),
                gradesByActivity = mapOf(
                    "a1" to mapOf(
                        "s1" to BigDecimal("4.0"),
                        "s2" to BigDecimal("2.0"),
                        "s3" to BigDecimal("4.0"),
                    ),
                    "a2" to mapOf(
                        "s1" to BigDecimal("2.0"),
                        "s2" to BigDecimal("2.0"),
                    ),
                    "draft" to mapOf("s3" to BigDecimal("0.0")),
                ),
            )
        )

        assertEquals(3, report.studentCount)
        assertEquals(BigDecimal("3.00"), report.average)
        assertEquals(1, report.passedCount)
        assertEquals(1, report.failedCount)
    }

    @Test
    fun report_with_no_students_has_no_average_or_final_results() {
        val report = buildCoordinatorSubjectReport(
            TeacherSubjectWorkspace(
                subject = TeacherSubject("subject", "Matemáticas", "Organización", "2026-II"),
                students = emptyList(),
                activities = emptyList(),
                gradesByActivity = emptyMap(),
            )
        )

        assertEquals(0, report.studentCount)
        assertNull(report.average)
        assertEquals(0, report.passedCount)
        assertEquals(0, report.failedCount)
    }
}
