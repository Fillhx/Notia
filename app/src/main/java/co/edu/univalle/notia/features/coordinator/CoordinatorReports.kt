package co.edu.univalle.notia.features.coordinator

import co.edu.univalle.notia.core.grades.GradedItem
import co.edu.univalle.notia.core.grades.GradeReport
import co.edu.univalle.notia.core.grades.SubjectStatus
import co.edu.univalle.notia.core.grades.buildGradeReport
import co.edu.univalle.notia.features.teacher.ActivityStatus
import co.edu.univalle.notia.features.teacher.TeacherSubjectWorkspace
import java.math.BigDecimal

data class CoordinatorSubjectReport(
    val subjectId: String,
    val subjectName: String,
    val studentCount: Int,
    val average: BigDecimal?,
    val passedCount: Int,
    val failedCount: Int,
)

fun buildCoordinatorSubjectReport(workspace: TeacherSubjectWorkspace): CoordinatorSubjectReport {
    val publishedActivities = workspace.activities
        .filter { it.status == ActivityStatus.PUBLISHED && it.percentage in 1..100 }
    val report: GradeReport = buildGradeReport(
        workspace.students.map { student ->
            publishedActivities.map { activity ->
                GradedItem(
                    percentage = activity.percentage,
                    grade = workspace.gradesByActivity[activity.id]?.get(student.id),
                )
            }
        }
    )

    return CoordinatorSubjectReport(
        subjectId = workspace.subject.id,
        subjectName = workspace.subject.name,
        studentCount = workspace.students.size,
        average = report.partialAverage,
        passedCount = report.counts[SubjectStatus.PASSED] ?: 0,
        failedCount = report.counts[SubjectStatus.FAILED] ?: 0,
    )
}
