package co.edu.univalle.notia.features.teacher

import co.edu.univalle.notia.core.grades.GradedItem
import co.edu.univalle.notia.core.grades.evaluatedWeight
import co.edu.univalle.notia.core.grades.partialGrade
import java.math.BigDecimal

/** Definitiva parcial "preliminar" que ve el docente (RF-15, RN-04), con el % ya evaluado. */
data class PreliminaryGrade(val value: BigDecimal, val evaluatedPercent: Int)

/**
 * RF-15 desde el docente: cuenta todas las notas registradas, publicadas o en borrador, porque
 * es una vista previa. El estudiante solo ve la calculada con notas publicadas.
 * `gradeOf(activityId)` da la nota del estudiante en esa actividad (null si no tiene).
 */
fun preliminaryGrade(activities: List<GradeActivity>, gradeOf: (activityId: String) -> BigDecimal?): PreliminaryGrade? {
    val items = activities
        .filter { it.percentage in 1..100 }
        .map { GradedItem(it.percentage, gradeOf(it.id)) }
    val value = partialGrade(items) ?: return null
    return PreliminaryGrade(value, evaluatedWeight(items))
}

/** "Preliminar 3.8 · 40 % evaluado". */
fun preliminaryText(grade: PreliminaryGrade): String =
    "Preliminar ${grade.value.toPlainString()} · ${grade.evaluatedPercent} % evaluado"
