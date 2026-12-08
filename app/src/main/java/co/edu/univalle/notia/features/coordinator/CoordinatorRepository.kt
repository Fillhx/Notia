package co.edu.univalle.notia.features.coordinator

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.SetOptions
import kotlinx.coroutines.tasks.await
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle

data class CoordinatorMember(
    val uid: String,
    val name: String,
    val code: String,
    val role: String,
) {
    val initials: String
        get() = name.split(" ").filter { it.isNotBlank() }.take(2)
            .joinToString("") { it.first().uppercase() }
}

data class CoordinatorPeriod(
    val id: String,
    val name: String,
    val startDate: String,
    val endDate: String,
)

data class CoordinatorSubject(
    val id: String,
    val name: String,
    val code: String,
    val description: String,
    val periodId: String,
    val teacherIds: List<String>,
    val studentIds: List<String>,
)

data class CoordinatorData(
    val organizationName: String,
    val inviteCode: String?,
    val members: List<CoordinatorMember>,
    val periods: List<CoordinatorPeriod>,
    val subjects: List<CoordinatorSubject>,
)

class CoordinatorRepository(
    private val auth: FirebaseAuth = FirebaseAuth.getInstance(),
    private val db: FirebaseFirestore = FirebaseFirestore.getInstance(),
) {
    private val orgId: String
        get() {
            val membership = co.edu.univalle.notia.features.organizations.ActiveOrganization.current
                ?: throw CoordinatorException("Selecciona una organización.")
            if (membership.role != co.edu.univalle.notia.features.organizations.Roles.COORDINATION) {
                throw CoordinatorException("Tu rol en esta organización no es Coordinación.")
            }
            return membership.orgId
        }

    suspend fun load(): CoordinatorData {
        val organization = organizationRef().get().await()
        val members = organizationRef().collection("members").get().await().documents.map { doc ->
            val data = doc.data.orEmpty()
            CoordinatorMember(
                uid = doc.id,
                name = data.text("nombre") ?: "Usuario",
                code = data.text("codigo") ?: doc.id.take(8),
                role = data.text("rol") ?: "Estudiante",
            )
        }.sortedBy { it.name.lowercase() }

        val periods = organizationRef().collection("periods").get().await().documents.map { doc ->
            val data = doc.data.orEmpty()
            CoordinatorPeriod(
                id = doc.id,
                name = data.text("nombre") ?: doc.id,
                startDate = data.text("fechaInicio") ?: "",
                endDate = data.text("fechaFin") ?: "",
            )
        }.sortedBy { it.name.lowercase() }

        val subjects = organizationRef().collection("subjects").get().await().documents.map { doc ->
            val data = doc.data.orEmpty()
            CoordinatorSubject(
                id = doc.id,
                name = data.text("nombre") ?: "Materia sin nombre",
                code = data.text("codigo") ?: "",
                description = data.text("descripcion") ?: "",
                periodId = data.text("periodoId") ?: "",
                teacherIds = data.stringList("docenteIds")
                    .ifEmpty { listOfNotNull(data.text("docenteId")) },
                studentIds = data.stringList("studentIds"),
            )
        }.sortedBy { it.name.lowercase() }

        return CoordinatorData(
            organizationName = organization.getString("nombre")
                ?: co.edu.univalle.notia.features.organizations.ActiveOrganization.current?.orgName.orEmpty(),
            inviteCode = organization.getString("codigoInvitacion"),
            members = members,
            periods = periods,
            subjects = subjects,
        )
    }

    suspend fun saveRole(memberId: String, role: String) {
        if (role !in listOf("Coordinación", "Docente", "Estudiante")) {
            throw CoordinatorException("El rol seleccionado no es válido.")
        }
        val members = organizationRef().collection("members")
        val memberRef = members.document(memberId)
        val member = memberRef.get().await()
        if (!member.exists()) throw CoordinatorException("El miembro ya no existe.")
        if (member.getString("rol") == role) return
        val subjects = organizationRef().collection("subjects")
        val assignedAsStudent = subjects.whereArrayContains("studentIds", memberId).limit(1).get().await()
        val assignedAsTeacher = subjects.whereArrayContains("docenteIds", memberId).limit(1).get().await()
        val assignedAsLegacyTeacher = subjects.whereEqualTo("docenteId", memberId).limit(1).get().await()
        if (!assignedAsStudent.isEmpty || !assignedAsTeacher.isEmpty || !assignedAsLegacyTeacher.isEmpty) {
            throw CoordinatorException("Quita primero a esta persona de sus materias antes de cambiar su rol.")
        }
        if (member.getString("rol") == "Coordinación" && role != "Coordinación") {
            val coordinators = members.get().await().documents.count { it.getString("rol") == "Coordinación" }
            if (coordinators <= 1) {
                throw CoordinatorException("La organización debe conservar al menos una persona en Coordinación.")
            }
        }
        memberRef.update("rol", role).await()
    }

    suspend fun savePeriod(period: CoordinatorPeriod) {
        if (period.name.isBlank()) throw CoordinatorException("Ingresa el nombre del periodo.")
        val start = parseDate(period.startDate)
        val end = parseDate(period.endDate)
        if (start == null || end == null || !start.isBefore(end)) {
            throw CoordinatorException("Ingresa fechas válidas y asegúrate de que el inicio sea anterior al fin.")
        }
        val periods = organizationRef().collection("periods")
        val existing = periods.get().await().documents
        if (existing.any { it.id != period.id && it.getString("nombre").equals(period.name, ignoreCase = true) }) {
            throw CoordinatorException("Ya existe un periodo con ese nombre.")
        }
        val ref = if (period.id.isBlank()) periods.document() else periods.document(period.id)
        ref.set(
            mapOf(
                "nombre" to period.name.trim(),
                "fechaInicio" to period.startDate.trim(),
                "fechaFin" to period.endDate.trim(),
            )
        ).await()
    }

    suspend fun deletePeriod(periodId: String) {
        val subjects = organizationRef().collection("subjects")
            .whereEqualTo("periodoId", periodId).limit(1).get().await()
        if (!subjects.isEmpty) throw CoordinatorException("No se puede eliminar un periodo que tiene materias.")
        organizationRef().collection("periods").document(periodId).delete().await()
    }

    suspend fun saveSubject(subject: CoordinatorSubject) {
        if (subject.name.isBlank() || subject.code.isBlank()) {
            throw CoordinatorException("El nombre y el código de la materia son obligatorios.")
        }
        val org = organizationRef()
        val periods = org.collection("periods").get().await().documents
        if (periods.none { it.id == subject.periodId }) {
            throw CoordinatorException("Selecciona un periodo existente.")
        }
        val subjects = org.collection("subjects")
        val existing = subjects.get().await().documents
        if (existing.any {
                it.id != subject.id &&
                    it.getString("codigo").equals(subject.code.trim(), ignoreCase = true) &&
                    it.getString("periodoId") == subject.periodId
            }
        ) {
            throw CoordinatorException("Ya existe una materia con ese código en el periodo.")
        }

        val ref = if (subject.id.isBlank()) subjects.document() else subjects.document(subject.id)
        val oldData = ref.get().await().data.orEmpty()
        val hasGrades = ref.collection("grades").limit(1).get().await().isEmpty.not()
        if (hasGrades && oldData["periodoId"] != subject.periodId) {
            throw CoordinatorException("No se puede cambiar el periodo de una materia que tiene notas.")
        }

        val teacherIds = subject.teacherIds.distinct()
        val studentIds = subject.studentIds.distinct()
        val memberIds = (teacherIds + studentIds).toSet()
        val members = org.collection("members")
        val selectedMembers = memberIds.map { id -> id to members.document(id).get().await() }.toMap()
        if (teacherIds.any { selectedMembers[it]?.getString("rol") != "Docente" }) {
            throw CoordinatorException("Cada docente asignado debe pertenecer a la organización con rol Docente.")
        }
        if (studentIds.any { selectedMembers[it]?.getString("rol") != "Estudiante" }) {
            throw CoordinatorException("Cada estudiante inscrito debe pertenecer a la organización con rol Estudiante.")
        }
        val teacherNames = teacherIds.mapNotNull { selectedMembers[it]?.getString("nombre") }
            .filter(String::isNotBlank)
            .joinToString(", ")

        ref.set(
            mapOf(
                "nombre" to subject.name.trim(),
                "codigo" to subject.code.trim().uppercase(),
                "descripcion" to subject.description.trim(),
                "periodoId" to subject.periodId,
                "docenteNombre" to teacherNames,
                "docenteIds" to teacherIds,
                "docenteId" to FieldValue.delete(),
                "studentIds" to studentIds,
            ),
            SetOptions.merge(),
        ).await()
    }

    suspend fun deleteSubject(subjectId: String) {
        val subject = organizationRef().collection("subjects").document(subjectId)
        if (!subject.collection("grades").limit(1).get().await().isEmpty) {
            throw CoordinatorException("No se puede eliminar una materia con notas registradas.")
        }
        if (!subject.collection("activities").limit(1).get().await().isEmpty) {
            throw CoordinatorException("Elimina primero las actividades de esta materia.")
        }
        if (!subject.collection("history").limit(1).get().await().isEmpty) {
            throw CoordinatorException("No se puede eliminar una materia con historial de notas.")
        }
        subject.delete().await()
    }

    private fun organizationRef() = db.collection("organizations").document(orgId)

    private fun parseDate(raw: String): LocalDate? = try {
        LocalDate.parse(
            raw.trim(),
            DateTimeFormatter.ofPattern("dd/MM/uuuu").withResolverStyle(ResolverStyle.STRICT),
        )
    } catch (_: Exception) {
        null
    }

    private fun Map<String, Any?>.text(key: String): String? =
        (this[key] as? String)?.trim()?.takeIf(String::isNotEmpty)

    private fun Map<String, Any?>.stringList(key: String): List<String> =
        (this[key] as? Collection<*>)?.mapNotNull { it as? String }?.distinct().orEmpty()
}

class CoordinatorException(message: String) : Exception(message)

internal fun Throwable.toCoordinatorMessage(): String = when (this) {
    is CoordinatorException -> message ?: "No se pudo completar la operación."
    is FirebaseFirestoreException -> when (code) {
        FirebaseFirestoreException.Code.PERMISSION_DENIED ->
            "Firestore rechazó la operación. Verifica tu rol y las reglas desplegadas."
        FirebaseFirestoreException.Code.UNAUTHENTICATED ->
            "Tu sesión expiró. Inicia sesión de nuevo."
        FirebaseFirestoreException.Code.UNAVAILABLE,
        FirebaseFirestoreException.Code.DEADLINE_EXCEEDED ->
            "No hay conexión con Firebase. Inténtalo de nuevo."
        else -> "No se pudo guardar o consultar la información."
    }
    else -> "Ocurrió un error inesperado. Inténtalo de nuevo."
}
