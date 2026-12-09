package co.edu.univalle.notia.features.coordinator

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PieChart
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.outlined.Book
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import co.edu.univalle.notia.ui.theme.ErrorBg
import co.edu.univalle.notia.ui.theme.ErrorText
import co.edu.univalle.notia.ui.theme.NotiaAccent
import co.edu.univalle.notia.ui.theme.NotiaBorder
import co.edu.univalle.notia.ui.theme.SuccessBg
import co.edu.univalle.notia.ui.theme.SuccessText
import co.edu.univalle.notia.ui.theme.WarningBg
import co.edu.univalle.notia.ui.theme.WarningText
import co.edu.univalle.notia.features.organizations.ActiveOrganization
import co.edu.univalle.notia.features.teacher.FirestoreTeacherRepository
import co.edu.univalle.notia.features.teacher.GradeHistoryScreen
import co.edu.univalle.notia.features.teacher.TeacherRepository
import co.edu.univalle.notia.features.teacher.TeacherRepositoryException
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

private typealias Member = CoordinatorMember
private typealias Period = CoordinatorPeriod
private typealias Subject = CoordinatorSubject

@Composable
fun CoordinatorScreen() {
    var bottomSection by remember { mutableIntStateOf(0) }
    var tabSection by remember { mutableIntStateOf(0) }
    val organization = ActiveOrganization.current
    val repository = remember { CoordinatorRepository() }
    val teacherRepository = remember { FirestoreTeacherRepository(allowCoordinatorRead = true) }
    var historySubject by remember(organization?.orgId) { mutableStateOf<Subject?>(null) }
    var data by remember(organization?.orgId) {
        mutableStateOf(
            CoordinatorData(
                organizationName = organization?.orgName.orEmpty(),
                inviteCode = organization?.inviteCode,
                members = emptyList(),
                periods = emptyList(),
                subjects = emptyList(),
            )
        )
    }
    var isLoading by remember(organization?.orgId) { mutableStateOf(true) }
    var loadError by remember(organization?.orgId) { mutableStateOf<String?>(null) }
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    suspend fun reload(): Boolean {
        isLoading = true
        loadError = null
        try {
            data = repository.load()
            return true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            loadError = e.toCoordinatorMessage()
            return false
        } finally {
            isLoading = false
        }
    }

    LaunchedEffect(organization?.orgId) {
        reload()
    }

    fun perform(message: String, operation: suspend () -> Unit) {
        scope.launch {
            try {
                operation()
                if (reload()) {
                    snackbarHostState.showSnackbar(message)
                } else {
                    snackbarHostState.showSnackbar("Se guardó el cambio, pero no se pudo actualizar la pantalla.")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                snackbarHostState.showSnackbar(e.toCoordinatorMessage())
            }
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                val destinations = listOf(
                    Triple("Panel", Icons.Default.PieChart, 0),
                    Triple("Reportes", Icons.AutoMirrored.Filled.List, 1),
                    Triple("Historial", Icons.Default.History, 2),
                    Triple("Perfil", Icons.Default.Person, 3)
                )
                destinations.forEach { (label, icon, index) ->
                    NavigationBarItem(
                        selected = bottomSection == index,
                        onClick = { bottomSection = index },
                        icon = { Icon(icon, contentDescription = label) },
                        label = { Text(label) }
                    )
                }
            }
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (isLoading) {
                androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            if (loadError != null) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(loadError.orEmpty(), modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = { scope.launch { reload() } }) { Text("Reintentar") }
                }
            }
            when (bottomSection) {
                0 -> CoordinatorPanel(
                    tabSection = tabSection,
                    onTabChange = { tabSection = it },
                    organizationName = data.organizationName,
                    inviteCode = data.inviteCode,
                    members = data.members,
                    periods = data.periods,
                    subjects = data.subjects,
                    isLoading = isLoading,
                    onSaveRole = { member, role ->
                        perform("Rol actualizado") { repository.saveRole(member.uid, role) }
                    },
                    onSavePeriod = { period ->
                        perform("Periodo guardado") { repository.savePeriod(period) }
                    },
                    onDeletePeriod = { period ->
                        perform("Periodo eliminado") { repository.deletePeriod(period.id) }
                    },
                    onSaveSubject = { subject ->
                        perform("Materia guardada") { repository.saveSubject(subject) }
                    },
                    onDeleteSubject = { subject ->
                        perform("Materia eliminada") { repository.deleteSubject(subject.id) }
                    },
                    onMessage = { scope.launch { snackbarHostState.showSnackbar(it) } }
                )
                1 -> ReportsSection(data.subjects, teacherRepository)
                2 -> {
                    val selectedSubject = historySubject
                    if (selectedSubject == null) {
                        HistorySection(data.subjects) { historySubject = it }
                    } else {
                        GradeHistoryScreen(
                            subjectId = selectedSubject.id,
                            onBack = { historySubject = null },
                            repository = teacherRepository,
                        )
                    }
                }
                3 -> ProfileSection()
            }
        }
    }
}

@Composable
private fun CoordinatorPanel(
    tabSection: Int,
    onTabChange: (Int) -> Unit,
    organizationName: String,
    inviteCode: String?,
    members: List<Member>,
    periods: List<Period>,
    subjects: List<Subject>,
    isLoading: Boolean,
    onSaveRole: (Member, String) -> Unit,
    onSavePeriod: (Period) -> Unit,
    onDeletePeriod: (Period) -> Unit,
    onSaveSubject: (Subject) -> Unit,
    onDeleteSubject: (Subject) -> Unit,
    onMessage: (String) -> Unit
) {
    var showSubjectDialog by remember { mutableStateOf(false) }
    var editingSubject by remember { mutableStateOf<Subject?>(null) }
    var showPeriodDialog by remember { mutableStateOf(false) }
    var editingPeriod by remember { mutableStateOf<Period?>(null) }
    var subjectForAssignments by remember { mutableStateOf<Subject?>(null) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp)
    ) {
        item {
            Spacer(Modifier.height(12.dp))
            Text("Coordinación", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text(organizationName, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(12.dp))
            InvitationCard(inviteCode, onMessage)
            Spacer(Modifier.height(16.dp))
        }
        item {
            TabRow(selectedTabIndex = tabSection, containerColor = MaterialTheme.colorScheme.background) {
                listOf("Materias", "Miembros", "Periodos").forEachIndexed { index, title ->
                    Tab(selected = tabSection == index, onClick = { onTabChange(index) }, text = { Text(title) })
                }
            }
            Spacer(Modifier.height(12.dp))
        }
        when (tabSection) {
            0 -> {
                item {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        OutlinedButton(onClick = { editingSubject = null; showSubjectDialog = true }) {
                            Icon(Icons.Default.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Nueva materia")
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                }
                if (!isLoading && subjects.isEmpty()) {
                    item { Text("Esta organización aún no tiene materias.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
                items(subjects, key = { it.id }) { subject ->
                    SubjectCard(
                        subject,
                        periods.firstOrNull { it.id == subject.periodId }?.name ?: "Sin periodo",
                        onEdit = { editingSubject = subject; showSubjectDialog = true },
                        onAssignments = { subjectForAssignments = subject },
                        onDelete = { onDeleteSubject(subject) },
                    )
                    Spacer(Modifier.height(8.dp))
                }
            }
            1 -> {
                if (!isLoading && members.isEmpty()) {
                    item { Text("Esta organización aún no tiene miembros adicionales.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
                items(members, key = { it.uid }) { member ->
                    MemberCard(member) { newRole ->
                        val coordinators = members.count { it.role == "Coordinación" }
                        if (member.role == "Coordinación" && newRole != "Coordinación" && coordinators == 1) {
                            onMessage("La organización debe tener al menos un Coordinación")
                        } else {
                            onSaveRole(member, newRole)
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                }
            }
            2 -> {
                item {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        OutlinedButton(onClick = { editingPeriod = null; showPeriodDialog = true }) {
                            Icon(Icons.Default.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Nuevo periodo")
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                }
                if (!isLoading && periods.isEmpty()) {
                    item { Text("Esta organización aún no tiene periodos.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
                items(periods, key = { it.id }) { period ->
                    PeriodCard(period, subjects.count { it.periodId == period.id },
                        onEdit = { editingPeriod = period; showPeriodDialog = true },
                        onDelete = { onDeletePeriod(period) })
                    Spacer(Modifier.height(8.dp))
                }
            }
        }
    }

    if (showSubjectDialog) {
        SubjectDialog(
            subject = editingSubject,
            periods = periods,
            existingSubjects = subjects,
            onDismiss = { showSubjectDialog = false },
            onSave = { saved ->
                onSaveSubject(saved)
                showSubjectDialog = false
            }
        )
    }
    if (showPeriodDialog) {
        PeriodDialog(
            period = editingPeriod,
            periods = periods,
            onDismiss = { showPeriodDialog = false },
            onSave = { saved ->
                onSavePeriod(saved)
                showPeriodDialog = false
            }
        )
    }
    subjectForAssignments?.let { subject ->
        AssignmentsDialog(
            subject = subject,
            members = members,
            onDismiss = { subjectForAssignments = null },
            onSave = { teacherIds, studentIds ->
                onSaveSubject(subject.copy(teacherIds = teacherIds, studentIds = studentIds))
                subjectForAssignments = null
            }
        )
    }
}

@Composable
private fun InvitationCard(inviteCode: String?, onMessage: (String) -> Unit) {
    val context = LocalContext.current
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primary), shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(16.dp)) {
            Text("Código de invitación", color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.82f), style = MaterialTheme.typography.labelSmall)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(inviteCode ?: "Sin código", color = MaterialTheme.colorScheme.onPrimary, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                IconButton(onClick = {
                    if (inviteCode != null) {
                        val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                        clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Código de invitación", inviteCode))
                        onMessage("Código copiado")
                    }
                }, enabled = inviteCode != null, modifier = Modifier.background(Color.White.copy(alpha = 0.12f), RoundedCornerShape(8.dp))) {
                    Icon(Icons.Default.ContentCopy, "Copiar código", tint = MaterialTheme.colorScheme.onPrimary)
                }
            }
        }
    }
}

@Composable
private fun MemberCard(member: Member, onRoleChange: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), border = BorderStroke(1.dp, NotiaBorder)) {
        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(42.dp).background(MaterialTheme.colorScheme.primary, RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
                Text(member.initials, color = Color.White, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(member.name, fontWeight = FontWeight.Bold)
                Text(member.code, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Box {
                OutlinedButton(onClick = { expanded = true }, contentPadding = PaddingValues(horizontal = 10.dp)) {
                    Text(member.role, maxLines = 1, style = MaterialTheme.typography.labelMedium)
                }
                androidx.compose.material3.DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                    listOf("Coordinación", "Docente", "Estudiante").forEach { role ->
                        DropdownMenuItem(text = { Text(role) }, onClick = { expanded = false; onRoleChange(role) })
                    }
                }
            }
        }
    }
}

@Composable
private fun SubjectCard(subject: Subject, periodName: String, onEdit: () -> Unit, onAssignments: () -> Unit, onDelete: () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), border = BorderStroke(1.dp, NotiaBorder)) {
        Column(Modifier.padding(14.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(40.dp).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f), RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
                    Icon(Icons.Outlined.Book, null, tint = MaterialTheme.colorScheme.primary)
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(subject.name, fontWeight = FontWeight.Bold)
                    Text("${subject.code} · $periodName", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text("${subject.studentIds.size}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onAssignments, modifier = Modifier.weight(1f)) { Text("Asignar") }
                OutlinedButton(onClick = onEdit, modifier = Modifier.weight(1f)) { Text("Editar") }
                IconButton(onClick = onDelete) { Icon(Icons.Default.Close, "Eliminar", tint = ErrorText) }
            }
        }
    }
}

@Composable
private fun PeriodCard(period: Period, subjectCount: Int, onEdit: () -> Unit, onDelete: () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), border = BorderStroke(1.dp, NotiaBorder)) {
        Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.CalendarMonth, null, tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(period.name, fontWeight = FontWeight.Bold)
                Text("${period.startDate} — ${period.endDate}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("$subjectCount materias", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            TextButton(onClick = onEdit) { Text("Editar") }
            IconButton(onClick = onDelete) { Icon(Icons.Default.Close, "Eliminar", tint = ErrorText) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SubjectDialog(subject: Subject?, periods: List<Period>, existingSubjects: List<Subject>, onDismiss: () -> Unit, onSave: (Subject) -> Unit) {
    var name by remember { mutableStateOf(subject?.name ?: "") }
    var code by remember { mutableStateOf(subject?.code ?: "") }
    var description by remember { mutableStateOf(subject?.description ?: "") }
    var periodId by remember { mutableStateOf(subject?.periodId ?: (periods.firstOrNull()?.id ?: "")) }
    var periodExpanded by remember { mutableStateOf(false) }
    val nameError = name.isBlank()
    val codeError = code.isBlank() || existingSubjects.any {
        it.id != subject?.id && it.code.equals(code.trim(), ignoreCase = true) && it.periodId == periodId
    }

    AlertDialog(onDismissRequest = onDismiss, title = { Text(if (subject == null) "Nueva materia" else "Editar materia") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(name, { name = it }, label = { Text("Nombre") }, isError = nameError, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(code, { code = it.uppercase() }, label = { Text("Código único") }, isError = codeError, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(description, { description = it }, label = { Text("Descripción (opcional)") }, modifier = Modifier.fillMaxWidth())
            if (periods.isNotEmpty()) {
                ExposedDropdownMenuBox(expanded = periodExpanded, onExpandedChange = { periodExpanded = it }) {
                    OutlinedTextField(
                        value = periods.firstOrNull { it.id == periodId }?.name ?: "",
                        onValueChange = {}, readOnly = true,
                        label = { Text("Periodo") }, trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(periodExpanded) },
                        modifier = Modifier.fillMaxWidth().menuAnchor()
                    )
                    ExposedDropdownMenu(expanded = periodExpanded, onDismissRequest = { periodExpanded = false }) {
                        periods.forEach { period -> DropdownMenuItem(text = { Text(period.name) }, onClick = { periodId = period.id; periodExpanded = false }) }
                    }
                }
            }
            if (subject != null) {
                Text(
                    "El periodo no puede cambiarse si la materia ya tiene notas registradas.",
                    style = MaterialTheme.typography.bodySmall,
                    color = WarningText,
                )
            }
        }
    }, confirmButton = { TextButton(enabled = !nameError && !codeError && periods.isNotEmpty() && periodId.isNotBlank(), onClick = {
        onSave(Subject(
            id = subject?.id.orEmpty(),
            name = name.trim(),
            code = code.trim().uppercase(),
            description = description.trim(),
            periodId = periodId,
            teacherIds = subject?.teacherIds.orEmpty(),
            studentIds = subject?.studentIds.orEmpty(),
        ))
    }) { Text("Guardar") } }, dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } })
}

@Composable
private fun PeriodDialog(period: Period?, periods: List<Period>, onDismiss: () -> Unit, onSave: (Period) -> Unit) {
    var name by remember { mutableStateOf(period?.name ?: "") }
    var start by remember { mutableStateOf(period?.startDate ?: "") }
    var end by remember { mutableStateOf(period?.endDate ?: "") }
    val nameError = name.isBlank() || periods.any { it.id != period?.id && it.name.equals(name.trim(), ignoreCase = true) }
    fun dateValue(raw: String): Int? {
        val parts = raw.split("/")
        if (parts.size != 3) return null
        val day = parts[0].toIntOrNull() ?: return null
        val month = parts[1].toIntOrNull() ?: return null
        val year = parts[2].toIntOrNull() ?: return null
        if (year < 1000 || month !in 1..12 || day !in 1..31) return null
        val leap = year % 400 == 0 || (year % 4 == 0 && year % 100 != 0)
        val days = listOf(31, if (leap) 29 else 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31)
        if (day > days[month - 1]) return null
        return year * 10000 + month * 100 + day
    }
    val dateError = dateValue(start) == null || dateValue(end) == null || (dateValue(start)!! >= dateValue(end)!!)

    AlertDialog(onDismissRequest = onDismiss, title = { Text(if (period == null) "Nuevo periodo" else "Editar periodo") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(name, { name = it }, label = { Text("Nombre") }, isError = nameError, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(start, { start = it }, label = { Text("Inicio (dd/mm/aaaa)") }, isError = dateError, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(end, { end = it }, label = { Text("Fin (dd/mm/aaaa)") }, isError = dateError, modifier = Modifier.fillMaxWidth())
        }
    }, confirmButton = { TextButton(enabled = !nameError && !dateError, onClick = {
        onSave(Period(period?.id.orEmpty(), name.trim(), start.trim(), end.trim()))
    }) { Text("Guardar") } }, dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } })
}

@Composable
private fun AssignmentsDialog(
    subject: Subject,
    members: List<Member>,
    onDismiss: () -> Unit,
    onSave: (List<String>, List<String>) -> Unit,
) {
    var selectedTeachers by remember(subject.id) { mutableStateOf(subject.teacherIds.toSet()) }
    var selectedStudents by remember(subject.id) { mutableStateOf(subject.studentIds.toSet()) }
    val teacherMembers = members.filter { it.role == "Docente" }
    val studentMembers = members.filter { it.role == "Estudiante" }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(subject.name) }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Docentes", fontWeight = FontWeight.Bold)
            teacherMembers.forEach { member ->
                val selected = member.uid in selectedTeachers
                Row(Modifier.fillMaxWidth().clickable {
                    selectedTeachers = if (selected) selectedTeachers - member.uid else selectedTeachers + member.uid
                }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(if (selected) Icons.Outlined.Check else Icons.Outlined.Book, null, tint = if (selected) SuccessText else MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.width(8.dp)); Text(member.name)
                }
            }
            Text("Estudiantes inscritos", fontWeight = FontWeight.Bold)
            studentMembers.forEach { member ->
                val selected = member.uid in selectedStudents
                Row(Modifier.fillMaxWidth().clickable {
                    selectedStudents = if (selected) selectedStudents - member.uid else selectedStudents + member.uid
                }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(if (selected) Icons.Outlined.Check else Icons.Outlined.Book, null, tint = if (selected) SuccessText else MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.width(8.dp)); Text(member.name)
                }
            }
            if (teacherMembers.isEmpty() || studentMembers.isEmpty()) {
                Text(
                    "Los miembros deben tener primero el rol correspondiente para poder asignarlos.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }, confirmButton = {
        TextButton(onClick = { onSave(selectedTeachers.toList(), selectedStudents.toList()) }) { Text("Guardar") }
    }, dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } })
}

@Composable
private fun ReportsSection(subjects: List<Subject>, repository: TeacherRepository) {
    var reports by remember { mutableStateOf<List<CoordinatorSubjectReport>>(emptyList()) }
    var isLoading by remember { mutableStateOf(true) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }

    LaunchedEffect(subjects, repository, attempt) {
        isLoading = true
        errorMessage = null
        try {
            reports = coroutineScope {
                subjects.map { subject ->
                    async { buildCoordinatorSubjectReport(repository.loadSubjectWorkspace(subject.id)) }
                }.awaitAll()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: TeacherRepositoryException) {
            errorMessage = e.message
        } catch (e: Exception) {
            errorMessage = "No fue posible cargar los reportes."
        } finally {
            isLoading = false
        }
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { Text("Reportes", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold); Text("Resumen académico por materia", color = MaterialTheme.colorScheme.onSurfaceVariant); Spacer(Modifier.height(4.dp)) }
        if (isLoading) {
            item { androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth()) }
        } else if (errorMessage != null) {
            item {
                Column {
                    Text(errorMessage.orEmpty(), color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = { attempt++ }) { Text("Reintentar") }
                }
            }
        } else if (reports.isEmpty()) {
            item { Text("Esta organización aún no tiene materias.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
        } else {
            items(reports, key = { it.subjectId }) { report ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, NotiaBorder),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(14.dp)) {
                        Text(report.subjectName, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "Promedio: ${report.average?.toPlainString() ?: "Sin notas"}",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text("Aprobados: ${report.passedCount} · Reprobados: ${report.failedCount}")
                        Text(
                            "Estudiantes inscritos: ${report.studentCount}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HistorySection(subjects: List<Subject>, onSelectSubject: (Subject) -> Unit) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { Text("Historial", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold); Text("Cambios publicados en las materias", color = MaterialTheme.colorScheme.onSurfaceVariant) }
        if (subjects.isEmpty()) {
            item { Text("Esta organización aún no tiene materias.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
        } else {
            item {
                Text(
                    "Selecciona una materia para consultar los cambios de sus notas publicadas.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            items(subjects, key = { it.id }) { subject ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, NotiaBorder),
                    modifier = Modifier.fillMaxWidth().clickable { onSelectSubject(subject) },
                ) {
                    Column(Modifier.padding(14.dp)) {
                        Text(subject.name, fontWeight = FontWeight.Bold)
                        Text(subject.code, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
private fun ProfileSection() {
    val user = FirebaseAuth.getInstance().currentUser
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.Top) {
        Text("Perfil", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(16.dp))
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), border = BorderStroke(1.dp, NotiaBorder), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                Icon(Icons.Default.Person, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(48.dp))
                Spacer(Modifier.height(8.dp))
                Text(user?.displayName?.takeIf(String::isNotBlank) ?: "Usuario", fontWeight = FontWeight.Bold)
                Text(user?.email.orEmpty(), color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("Coordinación", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
