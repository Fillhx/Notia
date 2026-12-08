package co.edu.univalle.notia.features.teacher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.math.BigDecimal

class PreliminaryGradeTest {

    private val activities = listOf(
        GradeActivity("p1", "Parcial 1", 25, ActivityStatus.PUBLISHED),
        GradeActivity("taller", "Taller", 15, ActivityStatus.PUBLISHED),
        GradeActivity("p2", "Parcial 2", 30, ActivityStatus.DRAFT),
        GradeActivity("final", "Examen final", 30, ActivityStatus.DRAFT),
    )

    private fun grades(vararg pairs: Pair<String, String>): (String) -> BigDecimal? {
        val map = pairs.associate { (id, value) -> id to BigDecimal(value) }
        return { map[it] }
    }

    @Test
    fun `sin notas no hay preliminar`() {
        assertNull(preliminaryGrade(activities, grades()))
    }

    @Test
    fun `promedia solo sobre el porcentaje evaluado`() {
        // (4.0×25 + 3.0×15) ÷ 40 = 3.625 → 3.6
        val result = preliminaryGrade(activities, grades("p1" to "4.0", "taller" to "3.0"))!!
        assertEquals(BigDecimal("3.6"), result.value)
        assertEquals(40, result.evaluatedPercent)
    }

    @Test
    fun `cuenta tambien las notas en borrador`() {
        // (4.0×25 + 2.0×30) ÷ 55 = 2.909… → 2.9
        val result = preliminaryGrade(activities, grades("p1" to "4.0", "p2" to "2.0"))!!
        assertEquals(BigDecimal("2.9"), result.value)
        assertEquals(55, result.evaluatedPercent)
    }

    @Test
    fun `redondeo half up de la definitiva parcial`() {
        // (3.0×50 + 2.9×50) ÷ 100 = 2.95 → 3.0 (RF-15)
        val half = listOf(
            GradeActivity("a", "A", 50, ActivityStatus.PUBLISHED),
            GradeActivity("b", "B", 50, ActivityStatus.PUBLISHED),
        )
        assertEquals(BigDecimal("3.0"), preliminaryGrade(half, grades("a" to "3.0", "b" to "2.9"))!!.value)
    }

    @Test
    fun `ignora actividades con porcentaje invalido`() {
        val withBroken = activities + GradeActivity("rota", "Rota", 0, ActivityStatus.DRAFT)
        val result = preliminaryGrade(withBroken, grades("p1" to "4.0", "rota" to "1.0"))!!
        assertEquals(BigDecimal("4.0"), result.value)
        assertEquals(25, result.evaluatedPercent)
    }

    @Test
    fun `texto de la preliminar`() {
        assertEquals("Preliminar 3.6 · 40 % evaluado", preliminaryText(PreliminaryGrade(BigDecimal("3.6"), 40)))
    }
}
