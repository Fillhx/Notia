package co.edu.univalle.notia.features.teacher

import java.math.BigDecimal

/** Datos de ejemplo solo para los @Preview de las pantallas del docente. */
internal object PreviewTeacherRepository : TeacherRepository {
    private val subject = TeacherSubject("prog-movil", "Programación Móvil", "Curso de Programación", "2026-II")
    private val students = listOf(
        EnrolledStudent("s1", "Ana Castaño", "2380412"),
        EnrolledStudent("s2", "Brayan Mejía", "2380377"),
        EnrolledStudent("s3", "Camila Rojas", "2380590"),
    )
    private val activities = listOf(
        GradeActivity("p1", "Parcial 1", 25, ActivityStatus.PUBLISHED),
        GradeActivity("taller", "Taller", 15, ActivityStatus.PUBLISHED),
        GradeActivity("p2", "Parcial 2", 30, ActivityStatus.DRAFT),
        GradeActivity("final", "Examen final", 30, ActivityStatus.DRAFT),
    )
    private val grades = mapOf(
        "p1" to mapOf("s1" to BigDecimal("4.0"), "s2" to BigDecimal("3.6"), "s3" to BigDecimal("2.8")),
        "taller" to mapOf("s1" to BigDecimal("4.2"), "s2" to BigDecimal("3.6")),
        "p2" to mapOf("s1" to BigDecimal("4.5")),
    )

    override suspend fun getSubjectOverviews() = listOf(
        TeacherSubjectOverview(subject, students.size, activities, grades.mapValues { it.value.size }),
        TeacherSubjectOverview(
            TeacherSubject("web", "Desarrollo Web", subject.organizationName, subject.periodName),
            studentCount = 8,
            activities = listOf(GradeActivity("w1", "Parcial 1", 30, ActivityStatus.DRAFT)),
            gradeCounts = emptyMap(),
        ),
    )

    override suspend fun loadSubjectWorkspace(subjectId: String) = TeacherSubjectWorkspace(
        subject = subject,
        students = students,
        activities = activities,
        gradesByActivity = grades,
        feedbackByActivity = mapOf("p2" to mapOf("s1" to "Buen manejo del estado de la pantalla.")),
    )

    override suspend fun loadHistory(subjectId: String): List<GradeChange> {
        val now = System.currentTimeMillis()
        return listOf(
            GradeChange("p1", "s1", BigDecimal("3.5"), BigDecimal("4.0"), "Laura Gómez", now - 25 * 60_000),
            GradeChange("taller", "s2", null, BigDecimal("3.6"), "Laura Gómez", now - 2 * 3_600_000),
            GradeChange("p1", "s3", BigDecimal("3.1"), BigDecimal("2.8"), "Laura Gómez", now - 26 * 3_600_000),
        )
    }

    override suspend fun saveDraft(subjectId: String, activityId: String, values: Map<String, BigDecimal?>) = Unit
    override suspend fun publishActivity(subjectId: String, activityId: String, values: Map<String, BigDecimal?>) = Unit
    override suspend fun updatePublishedGrades(subjectId: String, activityId: String, values: Map<String, BigDecimal?>) = Unit
    override suspend fun saveFeedback(subjectId: String, activityId: String, studentId: String, text: String?) = Unit
    override suspend fun saveScheme(subjectId: String, entries: List<SchemeEntry>) = Unit
}
