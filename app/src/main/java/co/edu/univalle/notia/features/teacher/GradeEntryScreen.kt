package co.edu.univalle.notia.features.teacher

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import co.edu.univalle.notia.R
import co.edu.univalle.notia.core.grades.PASSING_GRADE
import co.edu.univalle.notia.core.ui.NotiaPrimaryButton
import co.edu.univalle.notia.core.ui.NotiaSecondaryButton
import co.edu.univalle.notia.ui.theme.InterFontFamily
import co.edu.univalle.notia.ui.theme.NotiaBorder
import co.edu.univalle.notia.ui.theme.NotiaInk
import co.edu.univalle.notia.ui.theme.NotiaPaper
import co.edu.univalle.notia.ui.theme.NotiaPrimary
import co.edu.univalle.notia.ui.theme.NotiaSurface
import co.edu.univalle.notia.ui.theme.NotiaTextSecondary
import co.edu.univalle.notia.ui.theme.NotiaTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.math.BigDecimal

private const val AUTOSAVE_DELAY_MS = 1500L

/** Estado de la pantalla de registro de notas de una materia. */
private class GradeEntryState(
    private val repo: TeacherRepository,
    private val subjectId: String,
) {
    var subject by mutableStateOf<TeacherSubject?>(null)
        private set
    var students by mutableStateOf<List<EnrolledStudent>>(emptyList())
        private set
    var activities by mutableStateOf<List<GradeActivity>>(emptyList())
        private set
    private var gradesByActivity: Map<String, Map<String, BigDecimal>> = emptyMap()
    private var feedbackByActivity: Map<String, Map<String, String>> = emptyMap()

    /** Comentarios de la actividad seleccionada, por id de estudiante (RF-13). */
    var feedback by mutableStateOf<Map<String, String>>(emptyMap())
        private set

    var selectedId by mutableStateOf<String?>(null)
        private set
    var isLoading by mutableStateOf(true)
        private set
    var isSaving by mutableStateOf(false)
        private set
    var errorMessage by mutableStateOf<String?>(null)
        private set

    /** Texto de cada celda, por id de estudiante. */
    val inputs = mutableStateMapOf<String, String>()
    private var savedInputs by mutableStateOf(emptyMap<String, String>())
    var lastSavedAt by mutableStateOf<Long?>(null)
        private set

    val selected: GradeActivity?
        get() = activities.firstOrNull { it.id == selectedId }
    val isPublished: Boolean
        get() = selected?.status == ActivityStatus.PUBLISHED
    val totalPercentage: Int
        get() = activities.sumOf { it.percentage }
    val parsed: Map<String, GradeInput>
        get() = inputs.mapValues { parseGrade(it.value) }
    val isDirty: Boolean
        get() = inputs.toMap() != savedInputs
    val hasErrors: Boolean
        get() = parsed.values.any { it is GradeInput.Invalid }
    val missingCount: Int
        get() = parsed.values.count { it is GradeInput.Empty }

    /**
     * RF-15: definitiva parcial preliminar del estudiante. En la actividad abierta usa lo que se
     * está escribiendo, para que se actualice al instante.
     */
    fun preliminaryFor(studentId: String): PreliminaryGrade? = preliminaryGrade(activities) { activityId ->
        if (activityId == selectedId) {
            (parsed[studentId] as? GradeInput.Valid)?.value
        } else {
            gradesByActivity[activityId]?.get(studentId)
        }
    }

    suspend fun loadWorkspace(preferredActivityId: String? = selectedId) {
        isLoading = true
        errorMessage = null
        try {
            val workspace = repo.loadSubjectWorkspace(subjectId)
            subject = workspace.subject
            students = workspace.students
            activities = workspace.activities
            gradesByActivity = workspace.gradesByActivity
            feedbackByActivity = workspace.feedbackByActivity

            val targetActivityId = preferredActivityId
                ?.takeIf { id -> activities.any { it.id == id } }
                ?: activities.firstOrNull { it.status == ActivityStatus.DRAFT }?.id
                ?: activities.firstOrNull()?.id

            if (targetActivityId != null) {
                loadActivityInputs(targetActivityId)
            } else {
                selectedId = null
                inputs.clear()
                savedInputs = emptyMap()
                feedback = emptyMap()
            }
        } catch (e: Throwable) {
            errorMessage = (e as? TeacherRepositoryException)?.message
                ?: "No fue posible cargar la materia."
        } finally {
            isLoading = false
        }
    }

    fun loadActivityInputs(activityId: String) {
        if (activities.none { it.id == activityId }) return
        selectedId = activityId
        val grades = gradesByActivity[activityId].orEmpty()
        inputs.clear()
        students.forEach { inputs[it.id] = grades[it.id]?.toPlainString().orEmpty() }
        savedInputs = inputs.toMap()
        feedback = feedbackByActivity[activityId].orEmpty()
        lastSavedAt = null
    }

    suspend fun saveFeedback(studentId: String, text: String?) {
        val activityId = selectedId ?: return
        errorMessage = null
        try {
            repo.saveFeedback(subjectId, activityId, studentId, text)
            val updated = feedback.toMutableMap()
            if (text == null) updated.remove(studentId) else updated[studentId] = text
            feedback = updated
            feedbackByActivity = feedbackByActivity + (activityId to updated)
        } catch (e: Throwable) {
            errorMessage = (e as? TeacherRepositoryException)?.message
                ?: "No se pudo guardar el comentario."
        }
    }

    /** Notas listas para guardar: vacías se borran, las inválidas se dejan como estaban. */
    private fun gradesToSave(): Map<String, BigDecimal?> = parsed.mapNotNull { (studentId, input) ->
        when (input) {
            GradeInput.Empty -> studentId to null
            is GradeInput.Valid -> studentId to input.value
            is GradeInput.Invalid -> null
        }
    }.toMap()

    suspend fun saveDraft(): Boolean {
        val currentActivity = selected ?: return false
        if (isPublished || isSaving) return false
        isSaving = true
        errorMessage = null
        return try {
            val toSave = gradesToSave()
            repo.saveDraft(subjectId, currentActivity.id, toSave)
            val updatedGrades = gradesByActivity[currentActivity.id].orEmpty().toMutableMap()
            toSave.forEach { (studentId, gradeValue) ->
                if (gradeValue == null) updatedGrades.remove(studentId) else updatedGrades[studentId] = gradeValue
            }
            gradesByActivity = gradesByActivity + (currentActivity.id to updatedGrades)
            savedInputs = inputs.toMap()
            lastSavedAt = System.currentTimeMillis()
            true
        } catch (e: Throwable) {
            errorMessage = (e as? TeacherRepositoryException)?.message
                ?: "No se pudo guardar el borrador."
            false
        } finally {
            isSaving = false
        }
    }

    suspend fun publish(): Boolean {
        val currentActivity = selected ?: return false
        if (isSaving) return false
        isSaving = true
        errorMessage = null
        return try {
            val toSave = gradesToSave()
            repo.publishActivity(subjectId, currentActivity.id, toSave)
            lastSavedAt = System.currentTimeMillis()
            loadWorkspace(preferredActivityId = currentActivity.id)
            true
        } catch (e: Throwable) {
            errorMessage = (e as? TeacherRepositoryException)?.message
                ?: "No se pudieron publicar las notas."
            false
        } finally {
            isSaving = false
        }
    }

    suspend fun savePublishedChanges(): Boolean {
        val currentActivity = selected ?: return false
        if (isSaving) return false
        isSaving = true
        errorMessage = null
        return try {
            val toSave = gradesToSave()
            repo.updatePublishedGrades(subjectId, currentActivity.id, toSave)
            val updatedGrades = gradesByActivity[currentActivity.id].orEmpty().toMutableMap()
            toSave.forEach { (studentId, gradeValue) ->
                if (gradeValue == null) updatedGrades.remove(studentId) else updatedGrades[studentId] = gradeValue
            }
            gradesByActivity = gradesByActivity + (currentActivity.id to updatedGrades)
            savedInputs = inputs.toMap()
            lastSavedAt = System.currentTimeMillis()
            true
        } catch (e: Throwable) {
            errorMessage = (e as? TeacherRepositoryException)?.message
                ?: "No se pudieron guardar los cambios."
            false
        } finally {
            isSaving = false
        }
    }
}

private sealed interface PendingDialog {
    data object Publish : PendingDialog
    data object SavePublished : PendingDialog
    data class DiscardAndSwitch(val activityId: String) : PendingDialog

    /** Salir a otra pantalla (esquema o historial) con notas publicadas editadas sin guardar. */
    data class DiscardAndLeave(val then: () -> Unit) : PendingDialog
}

/** RF-11, RF-12, RF-13, RNF-06 · Figma "5. Docente · Registro de notas" y "9. Docente · Retroalimentación". */
@Composable
fun GradeEntryScreen(
    subjectId: String,
    onBack: () -> Unit,
    onEditScheme: () -> Unit,
    onOpenHistory: () -> Unit,
    repository: TeacherRepository = remember { FirestoreTeacherRepository() },
) {
    val scope = rememberCoroutineScope()
    val state = remember(subjectId, repository) { GradeEntryState(repository, subjectId) }
    var dialog by remember { mutableStateOf<PendingDialog?>(null) }
    var feedbackStudent by remember { mutableStateOf<EnrolledStudent?>(null) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }

    LaunchedEffect(subjectId, repository) {
        state.loadWorkspace()
    }

    LaunchedEffect(Unit) {
        while (true) {
            delay(1000)
            now = System.currentTimeMillis()
        }
    }

    // RNF-06: el borrador se guarda solo, poco después de dejar de escribir.
    LaunchedEffect(state.selectedId, state.isPublished) {
        snapshotFlow { state.inputs.toMap() }.collectLatest {
            if (state.selected != null && !state.isPublished && !state.hasErrors && state.isDirty) {
                delay(AUTOSAVE_DELAY_MS)
                state.saveDraft()
            }
        }
    }

    /** Antes de ir al esquema o al historial: guarda el borrador o pregunta si hay cambios publicados. */
    fun leaveTo(then: () -> Unit) {
        when {
            state.isPublished && state.isDirty -> dialog = PendingDialog.DiscardAndLeave(then)
            // Si el borrador no se pudo guardar se queda aquí: el error ya se muestra en pantalla.
            else -> scope.launch {
                if (!state.isDirty || state.saveDraft()) then()
            }
        }
    }

    fun switchActivity(activityId: String) {
        when {
            activityId == state.selectedId -> Unit
            state.isPublished && state.isDirty -> dialog = PendingDialog.DiscardAndSwitch(activityId)
            else -> scope.launch {
                state.saveDraft()
                state.loadActivityInputs(activityId)
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(NotiaPaper)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
    ) {
        when {
            state.isLoading -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = NotiaPrimary)
                }
            }
            state.subject == null && state.errorMessage != null -> {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 20.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = state.errorMessage!!,
                        style = MaterialTheme.typography.bodyMedium,
                        color = NotiaInk,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    NotiaSecondaryButton(
                        text = "Reintentar",
                        onClick = { scope.launch { state.loadWorkspace() } },
                    )
                }
            }
            else -> {
                val subject = state.subject
                val selectedActivity = state.selected

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp)
                ) {
                    Spacer(modifier = Modifier.height(8.dp))
                    SubjectHeader(
                        title = subject?.name ?: "Materia",
                        subtitle = listOfNotNull(subject?.organizationName, subject?.periodName)
                            .joinToString(" · "),
                        onBack = { leaveTo(onBack) }
                    )

                    if (state.errorMessage != null) {
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = state.errorMessage!!,
                            style = MaterialTheme.typography.bodySmall,
                            color = GradeError,
                        )
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "ACTIVIDAD",
                            style = SectionLabelStyle,
                            color = SectionLabel,
                        )
                        Text(
                            text = "Total: ${state.totalPercentage} % / 100 %",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = if (state.totalPercentage != 100) ChipWarnText else NotiaTextSecondary,
                        )
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    if (selectedActivity != null) {
                        ActivityCard(
                            activities = state.activities,
                            selected = selectedActivity,
                            saveStatus = saveStatusText(
                                isPublished = state.isPublished,
                                isDirty = state.isDirty,
                                isSaving = state.isSaving,
                                lastSavedAt = state.lastSavedAt,
                                now = now
                            ),
                            onSelect = ::switchActivity,
                            onEditScheme = { leaveTo(onEditScheme) },
                            onOpenHistory = { leaveTo(onOpenHistory) },
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        StudentsHeader(count = state.students.size)
                        Spacer(modifier = Modifier.height(12.dp))
                        if (state.students.isEmpty()) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(NotiaSurface, RoundedCornerShape(18.dp))
                                    .border(1.dp, NotiaBorder, RoundedCornerShape(18.dp))
                                    .padding(20.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = "No hay estudiantes inscritos en esta materia.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = NotiaTextSecondary,
                                )
                            }
                        } else {
                            StudentsCard(
                                students = state.students,
                                inputs = state.inputs,
                                parsed = state.parsed,
                                withFeedback = state.feedback.keys,
                                preliminaryOf = state::preliminaryFor,
                                onValueChange = { studentId, text ->
                                    state.inputs[studentId] = sanitizeGradeText(text)
                                },
                                onOpenFeedback = { feedbackStudent = it },
                            )
                        }
                    } else {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(NotiaSurface, RoundedCornerShape(18.dp))
                                .border(1.dp, NotiaBorder, RoundedCornerShape(18.dp))
                                .padding(20.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "Esta materia aún no tiene actividades. Crea el esquema de evaluación para empezar a registrar notas.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = NotiaTextSecondary,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(16.dp))
                }

                BottomActions(
                    hasActivity = selectedActivity != null,
                    hasStudents = state.students.isNotEmpty(),
                    totalPercentage = state.totalPercentage,
                    isPublished = state.isPublished,
                    isDirty = state.isDirty,
                    hasErrors = state.hasErrors,
                    isSaving = state.isSaving,
                    missingCount = state.missingCount,
                    onEditScheme = onEditScheme,
                    onSaveDraft = { scope.launch { state.saveDraft() } },
                    onPublish = { dialog = PendingDialog.Publish },
                    onSavePublished = { dialog = PendingDialog.SavePublished }
                )
            }
        }
    }

    when (val current = dialog) {
        PendingDialog.Publish -> ConfirmDialog(
            title = "¿Publicar ${state.selected?.name.orEmpty()}?",
            text = buildString {
                if (state.missingCount > 0) append("${missingText(state.missingCount)} sin nota. ")
                append("Los estudiantes verán sus notas y recibirán una notificación.")
            },
            confirmLabel = "Publicar",
            onConfirm = {
                dialog = null
                scope.launch { state.publish() }
            },
            onDismiss = { dialog = null }
        )
        PendingDialog.SavePublished -> ConfirmDialog(
            title = "¿Guardar cambios?",
            text = "Estas notas ya están publicadas: los estudiantes verán el cambio de inmediato, " +
                    "recibirán una notificación y el cambio quedará en el historial.",
            confirmLabel = "Guardar",
            onConfirm = {
                dialog = null
                scope.launch { state.savePublishedChanges() }
            },
            onDismiss = { dialog = null }
        )
        is PendingDialog.DiscardAndSwitch -> ConfirmDialog(
            title = "¿Descartar cambios?",
            text = "Hay cambios sin guardar en ${state.selected?.name.orEmpty()}.",
            confirmLabel = "Descartar",
            onConfirm = {
                state.loadActivityInputs(current.activityId)
                dialog = null
            },
            onDismiss = { dialog = null }
        )
        is PendingDialog.DiscardAndLeave -> ConfirmDialog(
            title = "¿Descartar cambios?",
            text = "Hay cambios sin guardar en ${state.selected?.name.orEmpty()}.",
            confirmLabel = "Descartar",
            onConfirm = {
                dialog = null
                current.then()
            },
            onDismiss = { dialog = null }
        )
        null -> Unit
    }

    val activity = state.selected
    val student = feedbackStudent
    if (activity != null && student != null) {
        FeedbackSheet(
            student = student,
            gradeText = state.inputs[student.id].orEmpty(),
            activity = activity,
            existing = state.feedback[student.id],
            onSave = { text -> scope.launch { state.saveFeedback(student.id, text) } },
            onDismiss = { feedbackStudent = null }
        )
    }
}

private fun missingText(count: Int) = if (count == 1) "Falta 1 nota" else "Faltan $count notas"

private fun saveStatusText(
    isPublished: Boolean,
    isDirty: Boolean,
    isSaving: Boolean,
    lastSavedAt: Long?,
    now: Long,
): String {
    if (isSaving) return "Guardando…"
    if (isDirty) return if (isPublished) "Cambios sin guardar" else "Sin guardar"
    if (lastSavedAt == null) return if (isPublished) "Visible para estudiantes" else "Oculto para estudiantes"
    val seconds = ((now - lastSavedAt) / 1000).coerceAtLeast(0)
    return when {
        seconds < 60 -> "Guardado hace $seconds s"
        else -> "Guardado hace ${seconds / 60} min"
    }
}

@Composable
private fun ActivityCard(
    activities: List<GradeActivity>,
    selected: GradeActivity,
    saveStatus: String,
    onSelect: (String) -> Unit,
    onEditScheme: () -> Unit,
    onOpenHistory: () -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(18.dp)

    Box {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(NotiaSurface)
                .border(1.dp, NotiaBorder, shape)
                .clickable { expanded = true }
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "${selected.name} · ${selected.percentage} %",
                    style = MaterialTheme.typography.titleMedium,
                    color = NotiaInk,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    onClick = onEditScheme,
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_pencil),
                        contentDescription = "Editar esquema de evaluación",
                        tint = NotiaPrimary,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "Editar",
                        style = MaterialTheme.typography.labelLarge,
                        color = NotiaPrimary,
                        maxLines = 1,
                    )
                }
                Icon(
                    painter = painterResource(R.drawable.ic_chevron_down),
                    contentDescription = "Cambiar actividad",
                    tint = NotiaInk,
                    modifier = Modifier.size(16.dp)
                )
            }
            Spacer(modifier = Modifier.height(10.dp))
            ActivityStatusChip(status = selected.status, long = true)
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = saveStatus,
                style = MaterialTheme.typography.bodySmall,
                color = NotiaTextSecondary,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            containerColor = NotiaSurface
        ) {
            activities.forEach { activity ->
                DropdownMenuItem(
                    text = {
                        Text(
                            text = "${activity.name} · ${activity.percentage} %",
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = if (activity.id == selected.id) FontWeight.SemiBold else FontWeight.Normal,
                            color = NotiaInk
                        )
                    },
                    trailingIcon = { ActivityStatusChip(status = activity.status, long = false) },
                    onClick = {
                        expanded = false
                        onSelect(activity.id)
                    }
                )
            }
            HorizontalDivider(color = RowDivider)
            MenuAction(R.drawable.ic_pencil, "Editar esquema de evaluación") {
                expanded = false
                onEditScheme()
            }
            MenuAction(R.drawable.ic_clock, "Ver historial de cambios") {
                expanded = false
                onOpenHistory()
            }
        }
    }
}

@Composable
private fun MenuAction(@DrawableRes icon: Int, text: String, onClick: () -> Unit) {
    DropdownMenuItem(
        text = {
            Text(
                text = text,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
                color = NotiaPrimary
            )
        },
        leadingIcon = {
            Icon(
                painter = painterResource(icon),
                contentDescription = null,
                tint = NotiaPrimary,
                modifier = Modifier.size(16.dp)
            )
        },
        onClick = onClick
    )
}

@Composable
private fun StudentsHeader(count: Int) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "ESTUDIANTES ($count)",
            style = SectionLabelStyle,
            color = SectionLabel,
            modifier = Modifier.weight(1f)
        )
        Text(text = "Escala 0.0 – 5.0", style = MaterialTheme.typography.bodySmall, color = NotiaTextSecondary)
    }
}

@Composable
private fun StudentsCard(
    students: List<EnrolledStudent>,
    inputs: Map<String, String>,
    parsed: Map<String, GradeInput>,
    withFeedback: Set<String>,
    preliminaryOf: (studentId: String) -> PreliminaryGrade?,
    onValueChange: (studentId: String, text: String) -> Unit,
    onOpenFeedback: (EnrolledStudent) -> Unit,
) {
    val shape = RoundedCornerShape(18.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(NotiaSurface, shape)
            .border(1.dp, NotiaBorder, shape)
            .padding(horizontal = 14.dp, vertical = 4.dp)
    ) {
        students.forEachIndexed { index, student ->
            val error = (parsed[student.id] as? GradeInput.Invalid)?.message
            StudentGradeRow(
                student = student,
                text = inputs[student.id].orEmpty(),
                isError = error != null,
                hasFeedback = student.id in withFeedback,
                preliminary = preliminaryOf(student.id),
                onValueChange = { onValueChange(student.id, it) },
                onOpenFeedback = { onOpenFeedback(student) },
            )
            if (error != null) GradeErrorLine(message = error)
            if (index < students.lastIndex) HorizontalDivider(thickness = 1.dp, color = RowDivider)
        }
    }
}

@Composable
private fun StudentGradeRow(
    student: EnrolledStudent,
    text: String,
    isError: Boolean,
    hasFeedback: Boolean,
    preliminary: PreliminaryGrade?,
    onValueChange: (String) -> Unit,
    onOpenFeedback: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 68.dp)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Tocar el nombre abre la retroalimentación (RF-13); la celda sigue siendo para la nota.
        Row(
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 56.dp)
                .clip(RoundedCornerShape(12.dp))
                .clickable(onClickLabel = "Comentar", onClick = onOpenFeedback),
            verticalAlignment = Alignment.CenterVertically
        ) {
            StudentAvatar(initials = student.initials)
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.padding(end = 12.dp)) {
                Text(
                    text = student.name,
                    style = MaterialTheme.typography.titleMedium,
                    color = NotiaInk,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(modifier = Modifier.height(2.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = student.code,
                        style = MaterialTheme.typography.bodySmall,
                        color = NotiaTextSecondary,
                        maxLines = 1,
                    )
                    if (hasFeedback) {
                        Text(text = " · ", style = MaterialTheme.typography.bodySmall, color = NotiaTextSecondary)
                        Icon(
                            painter = painterResource(R.drawable.ic_comment),
                            contentDescription = null,
                            tint = NotiaPrimary,
                            modifier = Modifier.size(12.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = "Con comentario",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium,
                            color = NotiaPrimary,
                            maxLines = 1,
                        )
                    }
                }
                if (preliminary != null) {
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = preliminaryText(preliminary),
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        // El número ya dice si va perdiendo; el color solo lo refuerza (RNF-09).
                        color = if (preliminary.value < PASSING_GRADE) GradeError else NotiaTextSecondary,
                        maxLines = 1,
                    )
                }
            }
        }
        GradeCell(
            text = text,
            isError = isError,
            contentDescription = "Nota de ${student.name}",
            onValueChange = onValueChange
        )
    }
}

/** Celda de nota de la guía de estilo: normal, vacía ("—") y error. */
@Composable
private fun GradeCell(
    text: String,
    isError: Boolean,
    contentDescription: String,
    onValueChange: (String) -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(12.dp)
    val color = if (isError) GradeError else NotiaInk

    BasicTextField(
        value = text,
        onValueChange = onValueChange,
        singleLine = true,
        cursorBrush = SolidColor(NotiaPrimary),
        textStyle = TextStyle(
            fontFamily = InterFontFamily,
            fontWeight = FontWeight.Bold,
            fontSize = 16.sp,
            textAlign = TextAlign.Center,
            color = color
        ),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Next),
        modifier = Modifier
            .width(68.dp)
            .height(44.dp)
            .background(NotiaSurface, shape)
            .border(
                width = if (focused && !isError) 2.dp else 1.dp,
                color = when {
                    isError -> GradeError
                    focused -> NotiaPrimary
                    else -> CellBorder
                },
                shape = shape
            )
            .onFocusChanged { focused = it.isFocused }
            .semantics { this.contentDescription = contentDescription },
        decorationBox = { innerTextField ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                if (text.isEmpty() && !focused) {
                    Text(
                        text = "—",
                        style = TextStyle(
                            fontFamily = InterFontFamily,
                            fontWeight = FontWeight.Medium,
                            fontSize = 16.sp,
                            textAlign = TextAlign.Center,
                        ),
                        color = EmptyDash,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                innerTextField()
            }
        }
    )
}

@Composable
internal fun GradeErrorLine(message: String, startPadding: Dp = 48.dp) {
    Row(
        modifier = Modifier.padding(start = startPadding, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_close_small),
            contentDescription = null,
            tint = GradeError,
            modifier = Modifier.size(12.dp)
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(text = message, style = MaterialTheme.typography.labelSmall, color = GradeError)
    }
}

@Composable
private fun BottomActions(
    hasActivity: Boolean,
    hasStudents: Boolean,
    totalPercentage: Int,
    isPublished: Boolean,
    isDirty: Boolean,
    hasErrors: Boolean,
    isSaving: Boolean,
    missingCount: Int,
    onEditScheme: () -> Unit,
    onSaveDraft: () -> Unit,
    onPublish: () -> Unit,
    onSavePublished: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        val schemeIncomplete = hasActivity && totalPercentage != 100
        when {
            !hasActivity -> NotiaPrimaryButton(
                text = "Crear esquema de evaluación",
                onClick = onEditScheme,
                modifier = Modifier.fillMaxWidth(),
            )
            !hasStudents -> Unit
            isPublished -> NotiaPrimaryButton(
                text = "Guardar cambios",
                onClick = onSavePublished,
                enabled = isDirty && !hasErrors && !isSaving,
                modifier = Modifier.fillMaxWidth(),
            )
            else -> Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                NotiaSecondaryButton(
                    text = "Guardar borrador",
                    onClick = onSaveDraft,
                    enabled = !isSaving,
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 4.dp)
                )
                NotiaPrimaryButton(
                    text = "Publicar notas",
                    onClick = onPublish,
                    modifier = Modifier.weight(1f),
                    enabled = !hasErrors && !isSaving && !schemeIncomplete,
                    leadingIcon = painterResource(R.drawable.ic_eye),
                    contentPadding = PaddingValues(horizontal = 8.dp)
                )
            }
        }

        Text(
            text = when {
                !hasActivity ->
                    "Define las actividades y su porcentaje para registrar notas."
                hasErrors ->
                    "Corrige las notas marcadas en rojo antes de continuar."
                schemeIncomplete ->
                    "El esquema suma $totalPercentage %: complétalo hasta 100 % con \"Editar\" para publicar."
                !hasStudents ->
                    "Cuando haya estudiantes inscritos en la materia podrás registrar sus notas aquí."
                isPublished ->
                    "Las notas están publicadas: los cambios se ven de inmediato y quedan en el historial."
                missingCount > 0 ->
                    "${missingText(missingCount)}. Al publicar, los estudiantes reciben una notificación."
                else ->
                    "Al publicar, los estudiantes reciben una notificación."
            },
            style = MaterialTheme.typography.bodySmall,
            color = when {
                hasErrors -> GradeError
                schemeIncomplete -> ChipWarnText
                else -> NotiaTextSecondary
            },
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Preview(showBackground = true, widthDp = 390, heightDp = 844)
@Composable
private fun GradeEntryScreenPreview() {
    NotiaTheme {
        Surface(color = NotiaPaper) {
            GradeEntryScreen(subjectId = "sub-1", onBack = {}, onEditScheme = {}, onOpenHistory = {}, repository = PreviewTeacherRepository)
        }
    }
}