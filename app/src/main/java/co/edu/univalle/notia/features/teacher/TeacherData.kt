package co.edu.univalle.notia.features.teacher

import java.math.BigDecimal

enum class ActivityStatus { DRAFT, PUBLISHED }

data class TeacherSubject(
    val id: String,
    val name: String,
    val organizationName: String,
    val periodName: String,
)

/** Actividad evaluativa del esquema de una materia (RF-10). */
data class GradeActivity(
    val id: String,
    val name: String,
    val percentage: Int,
    val status: ActivityStatus,
)

data class EnrolledStudent(
    val id: String,
    val name: String,
    val code: String,
) {
    val initials: String
        get() = name.split(" ").filter { it.isNotBlank() }.take(2).joinToString("") { it.first().uppercase() }
}

/** Actividad tal como queda al guardar el esquema (RF-10). `id = null` es una actividad nueva. */
data class SchemeEntry(
    val id: String?,
    val name: String,
    val percentage: Int,
)

/** Entrada del historial de cambios de notas publicadas (RF-19, RN-08). */
data class GradeChange(
    val activityId: String,
    val studentId: String,
    val oldValue: BigDecimal?,
    val newValue: BigDecimal?,
    val author: String,
    val timestamp: Long,
)

/** Lo que muestra cada tarjeta de "Mis materias". */
data class TeacherSubjectOverview(
    val subject: TeacherSubject,
    val studentCount: Int,
    val activities: List<GradeActivity>,
    /** Notas registradas por actividad (sin contar celdas vacías). */
    val gradeCounts: Map<String, Int>,
)
