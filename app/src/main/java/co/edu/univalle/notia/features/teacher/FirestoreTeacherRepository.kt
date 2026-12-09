package co.edu.univalle.notia.features.teacher

import co.edu.univalle.notia.features.organizations.ActiveOrganization
import co.edu.univalle.notia.features.organizations.OrganizationMembership
import co.edu.univalle.notia.features.organizations.Roles
import com.google.android.gms.tasks.Task
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.SetOptions
import com.google.firebase.firestore.WriteBatch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class TeacherRepositoryException(override val message: String, cause: Throwable? = null) : Exception(message, cause)

interface TeacherRepository {
    /** Materias asignadas al docente con lo necesario para "Mis materias". */
    suspend fun getSubjectOverviews(): List<TeacherSubjectOverview>
    suspend fun loadSubjectWorkspace(subjectId: String): TeacherSubjectWorkspace
    suspend fun saveDraft(subjectId: String, activityId: String, values: Map<String, BigDecimal?>)
    suspend fun publishActivity(subjectId: String, activityId: String, values: Map<String, BigDecimal?>)
    suspend fun updatePublishedGrades(subjectId: String, activityId: String, values: Map<String, BigDecimal?>)

    /** RF-13: guarda o quita (`text = null`) el comentario de un estudiante en una actividad. */
    suspend fun saveFeedback(subjectId: String, activityId: String, studentId: String, text: String?)

    /**
     * RF-10 y RN-03: reemplaza el esquema de la materia. Debe sumar 100 %; las actividades nuevas
     * quedan en borrador y no se elimina una actividad que tenga notas.
     */
    suspend fun saveScheme(subjectId: String, entries: List<SchemeEntry>)

    /** RF-19 y RN-08: cambios hechos a notas publicadas de la materia. */
    suspend fun loadHistory(subjectId: String): List<GradeChange>
}

data class TeacherSubjectWorkspace(
    val subject: TeacherSubject,
    val students: List<EnrolledStudent>,
    val activities: List<GradeActivity>,
    val gradesByActivity: Map<String, Map<String, BigDecimal>>,
    /** feedbackByActivity[activityId][studentId] (RF-13). */
    val feedbackByActivity: Map<String, Map<String, String>> = emptyMap(),
) {
    fun gradeCount(activityId: String): Int = gradesByActivity[activityId]?.size ?: 0
}

class FirestoreTeacherRepository(
    private val auth: FirebaseAuth = FirebaseAuth.getInstance(),
    private val db: FirebaseFirestore = FirebaseFirestore.getInstance(),
    private val activeOrganization: () -> OrganizationMembership? = { ActiveOrganization.current },
    private val allowCoordinatorRead: Boolean = false,
) : TeacherRepository {

    private data class Session(
        val uid: String,
        val orgId: String,
        val orgName: String,
        val isCoordinator: Boolean,
    )

    private fun session(allowCoordinator: Boolean = false): Session {
        val uid = auth.currentUser?.uid
            ?: throw TeacherRepositoryException("Inicia sesión para gestionar tus materias.")
        val org = activeOrganization()
        if (org == null || org.orgId.isBlank()) {
            throw TeacherRepositoryException("Selecciona una organización para ver tus materias.")
        }
        val isCoordinator = org.role == Roles.COORDINATION
        if (org.role != Roles.TEACHER && !(allowCoordinator && allowCoordinatorRead && isCoordinator)) {
            throw TeacherRepositoryException("Tu rol en esta organización no es Docente.")
        }
        return Session(uid = uid, orgId = org.orgId, orgName = org.orgName, isCoordinator = isCoordinator)
    }

    private fun orgRef(orgId: String): DocumentReference =
        db.collection("organizations").document(orgId)

    private fun subjectRef(orgId: String, subjectId: String): DocumentReference =
        orgRef(orgId).collection("subjects").document(subjectId)

    override suspend fun getSubjectOverviews(): List<TeacherSubjectOverview> = guarded {
        val s = session()
        val subjects = orgRef(s.orgId).collection("subjects")
        val legacySubjects = subjects.whereEqualTo("docenteId", s.uid).get().awaitTask()
        val assignedSubjects = subjects.whereArrayContains("docenteIds", s.uid).get().awaitTask()
        val subjectDocs = (legacySubjects.documents + assignedSubjects.documents).distinctBy { it.id }

        val periodNames = loadPeriodNames(s.orgId)
        coroutineScope {
            subjectDocs.map { doc ->
                async {
                    val data = doc.data.orEmpty()
                    val subRef = doc.reference
                    val activities = async { subRef.collection("activities").get().awaitTask() }
                    val grades = async { subRef.collection("grades").get().awaitTask() }
                    TeacherSubjectOverview(
                        subject = subjectFrom(doc.id, data, s.orgName, periodNames),
                        studentCount = studentIdsOf(data).size,
                        activities = activities.await().documents.map { activityFrom(it.id, it.data.orEmpty()) },
                        gradeCounts = gradesByActivity(grades.await().documents.map { it.data.orEmpty() })
                            .mapValues { it.value.size },
                    )
                }
            }.awaitAll()
        }.sortedBy { it.subject.name.lowercase() }
    }

    private fun subjectFrom(
        id: String,
        data: Map<String, Any?>,
        orgName: String,
        periodNames: Map<String, String>,
    ): TeacherSubject {
        val periodId = data.text("periodoId", "periodId")
        return TeacherSubject(
            id = id,
            name = data.text("nombre", "name") ?: "Materia sin nombre",
            organizationName = data.text("organizacionNombre", "organizationName") ?: orgName,
            periodName = data.text("periodoNombre", "periodName")
                ?: periodId?.let { periodNames[it] }
                ?: "Periodo actual",
        )
    }

    private fun studentIdsOf(subjectData: Map<String, Any?>): List<String> =
        (subjectData["studentIds"] as? Collection<*>)
            ?.mapNotNull { (it as? String)?.trim()?.takeIf(String::isNotEmpty) }
            ?.distinct()
            .orEmpty()

    private fun isPublishedRaw(raw: String?): Boolean =
        raw?.lowercase().let { it == "publicada" || it == "published" }

    private fun activityFrom(id: String, d: Map<String, Any?>) = GradeActivity(
        id = id,
        name = d.text("nombre", "name") ?: "Actividad",
        percentage = parsePercentage(d["porcentaje"] ?: d["percentage"]) ?: 0,
        status = if (isPublishedRaw(d.text("estado", "status"))) ActivityStatus.PUBLISHED else ActivityStatus.DRAFT,
    )

    /** gradesByActivity[activityId][studentId]; las celdas sin nota (solo comentario) no cuentan. */
    private fun gradesByActivity(gradeDocs: List<Map<String, Any?>>): Map<String, Map<String, BigDecimal>> {
        val result = mutableMapOf<String, MutableMap<String, BigDecimal>>()
        gradeDocs.forEach { d ->
            val activityId = d.text("activityId") ?: return@forEach
            val studentId = d.text("studentId") ?: return@forEach
            val parsed = parseGradeBigDecimal(d["nota"] ?: d["valor"] ?: d["grade"]) ?: return@forEach
            result.getOrPut(activityId) { mutableMapOf() }[studentId] = parsed
        }
        return result
    }

    /**
     * Quitar una nota no debe borrar el comentario (RF-13): si el documento tiene retroalimentación
     * solo se quita la nota; si no, se borra el documento.
     */
    private fun clearGrade(batch: WriteBatch, doc: DocumentSnapshot, rawStatus: String, now: Timestamp) {
        if (doc.data.orEmpty().text("retroalimentacion") != null) {
            batch.update(
                doc.reference,
                mapOf("nota" to FieldValue.delete(), "estado" to rawStatus, "actualizadoEn" to now)
            )
        } else {
            batch.delete(doc.reference)
        }
    }

    override suspend fun loadSubjectWorkspace(subjectId: String): TeacherSubjectWorkspace = guarded {
        val s = session(allowCoordinator = true)
        val subRef = subjectRef(s.orgId, subjectId)
        val subSnap = subRef.get().awaitTask()
        if (!subSnap.exists()) {
            throw TeacherRepositoryException("La materia no existe.")
        }
        val subData = subSnap.data.orEmpty()
        val teacherIds = (subData["docenteIds"] as? Collection<*>)
            ?.mapNotNull { it as? String }
            .orEmpty()
        val assigned = s.uid in teacherIds || subData.text("docenteId") == s.uid
        if (!assigned && !s.isCoordinator) {
            throw TeacherRepositoryException("No tienes asignada esta materia.")
        }

        val subject = subjectFrom(subSnap.id, subData, s.orgName, loadPeriodNames(s.orgId))
        val studentIds = studentIdsOf(subData)

        coroutineScope {
            val studentsDeferred = async { resolveStudents(s.orgId, studentIds) }
            val activitiesDeferred = async { subRef.collection("activities").get().awaitTask() }
            val gradesDeferred = async { subRef.collection("grades").get().awaitTask() }

            val activities = activitiesDeferred.await().documents.map { activityFrom(it.id, it.data.orEmpty()) }
            val gradeDocs = gradesDeferred.await().documents.map { it.data.orEmpty() }

            val feedbackByActivity = mutableMapOf<String, MutableMap<String, String>>()
            gradeDocs.forEach { d ->
                val activityId = d.text("activityId") ?: return@forEach
                val studentId = d.text("studentId") ?: return@forEach
                val feedback = d.text("retroalimentacion") ?: return@forEach
                feedbackByActivity.getOrPut(activityId) { mutableMapOf() }[studentId] = feedback
            }

            TeacherSubjectWorkspace(
                subject = subject,
                students = studentsDeferred.await(),
                activities = activities,
                gradesByActivity = gradesByActivity(gradeDocs),
                feedbackByActivity = feedbackByActivity,
            )
        }
    }

    override suspend fun saveDraft(
        subjectId: String,
        activityId: String,
        values: Map<String, BigDecimal?>,
    ) = guarded {
        val s = session()
        val subRef = subjectRef(s.orgId, subjectId)
        val actRef = subRef.collection("activities").document(activityId)
        val actSnap = actRef.get().awaitTask()
        val statusRaw = actSnap.data.orEmpty().text("estado", "status")?.lowercase()
        if (statusRaw == "publicada" || statusRaw == "published") {
            throw TeacherRepositoryException("La actividad ya está publicada.")
        }

        val now = Timestamp.now()
        val gradesCol = subRef.collection("grades")
        val existingSnap = gradesCol.whereEqualTo("activityId", activityId).get().awaitTask()
        val existingByStudent = existingSnap.documents.associateBy {
            it.data.orEmpty().text("studentId").orEmpty()
        }

        val batch = db.batch()
        values.forEach { (studentId, gradeValue) ->
            val existingDoc = existingByStudent[studentId]
            if (gradeValue == null) {
                existingDoc?.let { clearGrade(batch, it, "borrador", now) }
            } else {
                val targetRef = existingDoc?.reference ?: gradesCol.document("${activityId}_${studentId}")
                batch.set(
                    targetRef,
                    mapOf(
                        "studentId" to studentId,
                        "activityId" to activityId,
                        "nota" to gradeValue.toDouble(),
                        "estado" to "borrador",
                        "actualizadoEn" to now,
                    ),
                    SetOptions.merge()
                )
            }
        }
        batch.commit().awaitTask()
        Unit
    }

    override suspend fun publishActivity(
        subjectId: String,
        activityId: String,
        values: Map<String, BigDecimal?>,
    ) = guarded {
        val s = session()
        val subRef = subjectRef(s.orgId, subjectId)
        val actRef = subRef.collection("activities").document(activityId)
        val subSnap = subRef.get().awaitTask()
        val actSnap = actRef.get().awaitTask()

        val subjectName = subSnap.data.orEmpty().text("nombre", "name") ?: "Materia"
        val activityName = actSnap.data.orEmpty().text("nombre", "name") ?: "Actividad"
        val now = Timestamp.now()

        // RN-03: no se publica si el esquema no suma exactamente 100 %.
        val schemeTotal = subRef.collection("activities").get().awaitTask().documents
            .sumOf { activityFrom(it.id, it.data.orEmpty()).percentage }
        if (schemeTotal != 100) {
            throw TeacherRepositoryException(
                "El esquema suma $schemeTotal %. Complétalo hasta 100 % antes de publicar."
            )
        }

        val gradesCol = subRef.collection("grades")
        val existingSnap = gradesCol.whereEqualTo("activityId", activityId).get().awaitTask()
        val existingByStudent = existingSnap.documents.associateBy {
            it.data.orEmpty().text("studentId").orEmpty()
        }
        val noticesCol = orgRef(s.orgId).collection("notices")

        val batch = db.batch()
        batch.update(actRef, mapOf("estado" to "publicada", "actualizadoEn" to now))

        values.forEach { (studentId, gradeValue) ->
            val existingDoc = existingByStudent[studentId]
            if (gradeValue == null) {
                existingDoc?.let { clearGrade(batch, it, "publicada", now) }
            } else {
                val targetRef = existingDoc?.reference ?: gradesCol.document("${activityId}_${studentId}")
                batch.set(
                    targetRef,
                    mapOf(
                        "studentId" to studentId,
                        "activityId" to activityId,
                        "nota" to gradeValue.toDouble(),
                        "estado" to "publicada",
                        "actualizadoEn" to now,
                    ),
                    SetOptions.merge()
                )
                val noticeRef = noticesCol.document()
                batch.set(
                    noticeRef,
                    mapOf(
                        "studentId" to studentId,
                        "subjectId" to subjectId,
                        "subjectName" to subjectName,
                        "activityId" to activityId,
                        "activityName" to activityName,
                        "type" to "grade_published",
                        "createdAt" to now,
                        "read" to false,
                    )
                )
            }
        }

        batch.commit().awaitTask()
        Unit
    }

    override suspend fun updatePublishedGrades(
        subjectId: String,
        activityId: String,
        values: Map<String, BigDecimal?>,
    ) = guarded {
        val s = session()
        val subRef = subjectRef(s.orgId, subjectId)
        val actRef = subRef.collection("activities").document(activityId)
        val subSnap = subRef.get().awaitTask()
        val actSnap = actRef.get().awaitTask()

        val subjectName = subSnap.data.orEmpty().text("nombre", "name") ?: "Materia"
        val activityName = actSnap.data.orEmpty().text("nombre", "name") ?: "Actividad"
        val now = Timestamp.now()

        val gradesCol = subRef.collection("grades")
        val historyCol = subRef.collection("history")
        val noticesCol = orgRef(s.orgId).collection("notices")

        val existingSnap = gradesCol.whereEqualTo("activityId", activityId).get().awaitTask()
        val existingByStudent = existingSnap.documents.associateBy {
            it.data.orEmpty().text("studentId").orEmpty()
        }

        val batch = db.batch()
        values.forEach { (studentId, newGrade) ->
            val existingDoc = existingByStudent[studentId]
            val oldGrade = existingDoc?.data?.get("nota")?.let { parseGradeBigDecimal(it) }
            val changed = when {
                oldGrade == null && newGrade == null -> false
                oldGrade == null || newGrade == null -> true
                else -> oldGrade.compareTo(newGrade) != 0
            }
            if (!changed) return@forEach

            if (newGrade == null) {
                existingDoc?.let { clearGrade(batch, it, "publicada", now) }
            } else {
                val targetRef = existingDoc?.reference ?: gradesCol.document("${activityId}_${studentId}")
                batch.set(
                    targetRef,
                    mapOf(
                        "studentId" to studentId,
                        "activityId" to activityId,
                        "nota" to newGrade.toDouble(),
                        "estado" to "publicada",
                        "actualizadoEn" to now,
                    ),
                    SetOptions.merge()
                )
            }

            batch.set(
                historyCol.document(),
                mapOf(
                    "activityId" to activityId,
                    "studentId" to studentId,
                    "oldValue" to oldGrade?.toDouble(),
                    "newValue" to newGrade?.toDouble(),
                    "authorId" to s.uid,
                    "timestamp" to now,
                )
            )

            batch.set(
                noticesCol.document(),
                mapOf(
                    "studentId" to studentId,
                    "subjectId" to subjectId,
                    "subjectName" to subjectName,
                    "activityId" to activityId,
                    "activityName" to activityName,
                    "type" to "grade_edited",
                    "createdAt" to now,
                    "read" to false,
                )
            )
        }

        batch.commit().awaitTask()
        Unit
    }

    override suspend fun saveFeedback(
        subjectId: String,
        activityId: String,
        studentId: String,
        text: String?,
    ) = guarded {
        val s = session()
        val subRef = subjectRef(s.orgId, subjectId)
        val actSnap = subRef.collection("activities").document(activityId).get().awaitTask()
        if (!actSnap.exists()) throw TeacherRepositoryException("La actividad no existe.")
        // El comentario se ve con la misma regla que la nota: solo si la actividad está publicada (RN-06).
        val rawStatus = if (isPublishedRaw(actSnap.data.orEmpty().text("estado", "status"))) "publicada" else "borrador"

        val gradesCol = subRef.collection("grades")
        val existing = gradesCol
            .whereEqualTo("activityId", activityId)
            .whereEqualTo("studentId", studentId)
            .get().awaitTask().documents.firstOrNull()
        val now = Timestamp.now()

        if (text != null) {
            (existing?.reference ?: gradesCol.document("${activityId}_${studentId}")).set(
                mapOf(
                    "studentId" to studentId,
                    "activityId" to activityId,
                    "estado" to rawStatus,
                    "retroalimentacion" to text,
                    "actualizadoEn" to now,
                ),
                SetOptions.merge()
            ).awaitTask()
        } else if (existing != null) {
            val hasGrade = parseGradeBigDecimal(existing.data.orEmpty()["nota"]) != null
            if (hasGrade) {
                existing.reference.update(
                    mapOf("retroalimentacion" to FieldValue.delete(), "actualizadoEn" to now)
                ).awaitTask()
            } else {
                existing.reference.delete().awaitTask()
            }
        }
        Unit
    }

    override suspend fun saveScheme(subjectId: String, entries: List<SchemeEntry>) = guarded {
        if (entries.any { it.name.isBlank() || it.percentage !in 1..100 }) {
            throw TeacherRepositoryException("Revisa el nombre y el porcentaje de cada actividad.")
        }
        if (entries.sumOf { it.percentage } != 100) {
            throw TeacherRepositoryException("Los porcentajes deben sumar exactamente 100 %.")
        }
        val s = session()
        val subRef = subjectRef(s.orgId, subjectId)
        val activitiesCol = subRef.collection("activities")
        val currentDocs = activitiesCol.get().awaitTask().documents
        val gradeDocs = subRef.collection("grades").get().awaitTask().documents
        val gradedActivityIds = gradesByActivity(gradeDocs.map { it.data.orEmpty() }).keys

        val keptIds = entries.mapNotNull { it.id }.toSet()
        val removed = currentDocs.filter { it.id !in keptIds }
        removed.firstOrNull { it.id in gradedActivityIds }?.let { doc ->
            val name = doc.data.orEmpty().text("nombre", "name") ?: "Una actividad"
            throw TeacherRepositoryException("$name tiene notas y no se puede eliminar.")
        }
        val currentIds = currentDocs.map { it.id }.toSet()
        if (entries.any { it.id != null && it.id !in currentIds }) {
            throw TeacherRepositoryException("El esquema cambió mientras lo editabas. Vuelve a abrirlo.")
        }

        val now = Timestamp.now()
        val batch = db.batch()
        removed.forEach { doc ->
            batch.delete(doc.reference)
            // Celdas sin nota de esa actividad (vacías o solo con comentario).
            gradeDocs.filter { it.data.orEmpty().text("activityId") == doc.id }.forEach { batch.delete(it.reference) }
        }
        entries.forEach { entry ->
            val fields = mapOf(
                "nombre" to entry.name.trim(),
                "porcentaje" to entry.percentage,
                "actualizadoEn" to now,
            )
            if (entry.id == null) {
                batch.set(activitiesCol.document(), fields + ("estado" to "borrador"))
            } else {
                batch.update(activitiesCol.document(entry.id), fields)
            }
        }
        batch.commit().awaitTask()
        Unit
    }

    override suspend fun loadHistory(subjectId: String): List<GradeChange> = guarded {
        val s = session(allowCoordinator = true)
        val docs = subjectRef(s.orgId, subjectId).collection("history").get().awaitTask().documents
            .map { it.data.orEmpty() }
        val authorNames = coroutineScope {
            docs.mapNotNull { it.text("authorId") }.distinct().map { authorId ->
                async { authorId to authorName(s, authorId) }
            }.awaitAll().toMap()
        }
        docs.mapNotNull { d ->
            val timestamp = (d["timestamp"] as? Timestamp)?.toDate()?.time ?: return@mapNotNull null
            GradeChange(
                activityId = d.text("activityId") ?: return@mapNotNull null,
                studentId = d.text("studentId") ?: return@mapNotNull null,
                oldValue = parseGradeBigDecimal(d["oldValue"]),
                newValue = parseGradeBigDecimal(d["newValue"]),
                author = d.text("authorId")?.let { authorNames[it] } ?: "Docente",
                timestamp = timestamp,
            )
        }
    }

    private suspend fun authorName(s: Session, authorId: String): String {
        if (authorId == s.uid) {
            auth.currentUser?.displayName?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        }
        return try {
            orgRef(s.orgId).collection("members").document(authorId).get().awaitTask()
                .data.orEmpty().text("nombre", "name")
        } catch (_: Exception) {
            null
        } ?: "Docente"
    }

    private suspend fun loadPeriodNames(orgId: String): Map<String, String> = try {
        orgRef(orgId).collection("periods").get().awaitTask().documents.associate { doc ->
            val name = doc.data.orEmpty().text("nombre", "name") ?: doc.id
            doc.id to name
        }
    } catch (_: Exception) {
        emptyMap()
    }

    private suspend fun resolveStudents(orgId: String, studentIds: List<String>): List<EnrolledStudent> {
        if (studentIds.isEmpty()) return emptyList()
        return coroutineScope {
            studentIds.map { studentId ->
                async {
                    val memberData = try {
                        orgRef(orgId).collection("members").document(studentId).get().awaitTask().data.orEmpty()
                    } catch (_: Exception) {
                        emptyMap()
                    }
                    val userData = try {
                        db.collection("users").document(studentId).get().awaitTask().data.orEmpty()
                    } catch (_: Exception) {
                        emptyMap()
                    }
                    val name = memberData.text("nombre", "name")
                        ?: userData.text("nombre", "name")
                        ?: "Estudiante"
                    val code = memberData.text("codigo", "code")
                        ?: userData.text("codigo", "code")
                        ?: studentId.take(8)
                    EnrolledStudent(id = studentId, name = name, code = code)
                }
            }.awaitAll().sortedBy { it.name.lowercase() }
        }
    }

    private fun Map<String, Any?>.text(vararg keys: String): String? =
        keys.firstNotNullOfOrNull { key ->
            (this[key] as? String)?.trim()?.takeIf { it.isNotEmpty() }
        }

    private fun parseGradeBigDecimal(raw: Any?): BigDecimal? {
        val text = when (raw) {
            is Number -> raw.toString()
            is String -> raw.trim().replace(',', '.')
            else -> return null
        }
        val value = text.toBigDecimalOrNull() ?: return null
        if (value < BigDecimal.ZERO || value > BigDecimal("5.0")) return null
        return value.setScale(1, RoundingMode.HALF_UP)
    }

    private fun parsePercentage(raw: Any?): Int? {
        val bd = when (raw) {
            is Number -> raw.toString().toBigDecimalOrNull()
            is String -> raw.trim().toBigDecimalOrNull()
            else -> null
        } ?: return null
        return try {
            bd.intValueExact().takeIf { it in 1..100 }
        } catch (_: ArithmeticException) {
            null
        }
    }

    private suspend fun <T> guarded(block: suspend () -> T): T = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: TeacherRepositoryException) {
        throw e
    } catch (e: FirebaseNetworkException) {
        throw TeacherRepositoryException("Sin conexión. Revisa tu internet e inténtalo de nuevo.", e)
    } catch (e: FirebaseFirestoreException) {
        val msg = when (e.code) {
            FirebaseFirestoreException.Code.PERMISSION_DENIED ->
                "No tienes permiso para realizar esta acción en Firestore."
            FirebaseFirestoreException.Code.UNAUTHENTICATED ->
                "Tu sesión expiró. Inicia sesión de nuevo."
            FirebaseFirestoreException.Code.UNAVAILABLE,
            FirebaseFirestoreException.Code.DEADLINE_EXCEEDED ->
                "No hay conexión con el servidor. Inténtalo de nuevo."
            else -> "Error al consultar o guardar los datos en Firestore."
        }
        throw TeacherRepositoryException(msg, e)
    } catch (e: Exception) {
        throw TeacherRepositoryException("Ocurrió un error inesperado. Inténtalo de nuevo.", e)
    }
}

private suspend fun <T> Task<T>.awaitTask(): T = suspendCancellableCoroutine { continuation ->
    addOnSuccessListener { continuation.resume(it) }
    addOnFailureListener { continuation.resumeWithException(it) }
    addOnCanceledListener { continuation.cancel() }
}