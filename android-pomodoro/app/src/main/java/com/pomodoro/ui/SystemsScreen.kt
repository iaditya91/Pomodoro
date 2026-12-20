package com.pomodoro.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.AlertDialog
import androidx.compose.material.Card
import androidx.compose.material.Checkbox
import androidx.compose.material.CheckboxDefaults
import androidx.compose.material.Divider
import androidx.compose.material.DropdownMenu
import androidx.compose.material.DropdownMenuItem
import androidx.compose.material.Icon
import androidx.compose.material.IconButton
import androidx.compose.material.LinearProgressIndicator
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedButton
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.material.TextFieldDefaults
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.livedata.observeAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.gson.Gson
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun SystemsScreen(viewModel: TimerViewModel) {
    val systems by viewModel.systems.observeAsState(emptyList())
    // The system being built or edited, held as JSON so a half-filled form survives
    // switching tabs and rotating the screen.
    var draftJson by rememberSaveable { mutableStateOf<String?>(null) }
    val draft = remember(draftJson) { draftJson?.let { Gson().fromJson(it, PomoSystem::class.java) } }
    val setDraft: (PomoSystem?) -> Unit = { draftJson = it?.let { s -> Gson().toJson(s) } }
    var deleting by remember { mutableStateOf<PomoSystem?>(null) }
    var browsing by rememberSaveable { mutableStateOf(false) }

    deleting?.let { system ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete system?") },
            text = { Text("\"${system.name}\" and its output history and reviews will be removed.") },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.deleteSystem(system.id)
                    deleting = null
                }) { Text("Delete", color = MaterialTheme.colors.error) }
            },
            dismissButton = {
                TextButton(onClick = { deleting = null }) { Text("Cancel") }
            }
        )
    }

    // The form gets its own scroll position, so it opens at the top even when
    // Edit was tapped far down the list.
    key(draft?.id) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colors.background)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
        ) {
            Spacer(modifier = Modifier.height(24.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Systems",
                        style = MaterialTheme.typography.h5,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colors.onBackground
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "${systems.size} system${if (systems.size != 1) "s" else ""}",
                        style = MaterialTheme.typography.body2,
                        color = MaterialTheme.colors.onBackground.copy(alpha = 0.5f)
                    )
                }
                if (draft == null && !browsing) {
                    TextButton(onClick = { browsing = true }) { Text("Templates", fontWeight = FontWeight.Bold) }
                    Spacer(modifier = Modifier.width(4.dp))
                    IconButton(
                        onClick = { setDraft(PomoSystem()) },
                        modifier = Modifier
                            .size(48.dp)
                            .background(MaterialTheme.colors.primary, RoundedCornerShape(12.dp))
                    ) {
                        Icon(
                            imageVector = Icons.Default.Add,
                            contentDescription = "Add system",
                            tint = MaterialTheme.colors.onPrimary,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            if (draft != null) {
                SystemForm(
                    draft = draft,
                    isEdit = systems.any { it.id == draft.id },
                    onChange = setDraft,
                    onSave = {
                        viewModel.saveSystem(it)
                        setDraft(null)
                    },
                    onCancel = { setDraft(null) }
                )
            } else if (browsing) {
                TemplateLibrary(
                    added = systems.map { it.name }.toSet(),
                    onAdd = { viewModel.saveSystem(it.copy(id = System.nanoTime(), createdAt = System.currentTimeMillis())) },
                    onDone = { browsing = false }
                )
            } else if (systems.isEmpty()) {
                EmptySystemsPlaceholder(onBrowse = { browsing = true })
            } else {
                systems.forEach { system ->
                    key(system.id) {
                        SystemCard(
                            system = system,
                            onLogOutput = { viewModel.logSystemOutput(system.id) },
                            onUndoOutput = { viewModel.undoSystemOutput(system.id) },
                            onReview = { viewModel.addSystemReview(system.id, it) },
                            onEdit = { setDraft(system) },
                            onDelete = { deleting = system }
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                    }
                }
            }

            Spacer(modifier = Modifier.height(80.dp))
        }
    }
}

@Composable
private fun EmptySystemsPlaceholder(onBrowse: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = "No systems yet",
            style = MaterialTheme.typography.h6,
            color = MaterialTheme.colors.onBackground.copy(alpha = 0.6f)
        )
        Spacer(modifier = Modifier.height(12.dp))
        Text(
            text = "1. Output: one measurable result\n" +
                "2. Input: the trigger, time block and materials\n" +
                "3. Process: a 3 to 5 step checklist\n" +
                "4. Feedback: check weekly, fix one thing",
            style = MaterialTheme.typography.body2,
            color = MaterialTheme.colors.onBackground.copy(alpha = 0.5f)
        )
        Spacer(modifier = Modifier.height(12.dp))
        TextButton(onClick = onBrowse) {
            Text("Browse ready-made systems", fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun SystemForm(
    draft: PomoSystem,
    isEdit: Boolean,
    onChange: (PomoSystem) -> Unit,
    onSave: (PomoSystem) -> Unit,
    onCancel: () -> Unit
) {
    // Show a few step fields by default; only MIN_SYSTEM_STEPS need to be filled.
    val steps = draft.steps + List((DEFAULT_SYSTEM_STEP_FIELDS - draft.steps.size).coerceAtLeast(0)) { "" }
    val filledSteps = steps.map { it.trim() }.filter { it.isNotEmpty() }

    val missing = when {
        draft.name.isBlank() -> "Give the system a name"
        draft.output.isBlank() -> "Describe the output"
        draft.weeklyTarget <= 0 -> "Set a weekly target"
        draft.cue.isBlank() -> "Describe the trigger cue"
        filledSteps.size < MIN_SYSTEM_STEPS -> "Write at least $MIN_SYSTEM_STEPS step"
        else -> null
    }

    Card(
        backgroundColor = MaterialTheme.colors.surface,
        shape = RoundedCornerShape(16.dp),
        elevation = 2.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = if (isEdit) "Edit System" else "New System",
                style = MaterialTheme.typography.subtitle1,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colors.onSurface
            )
            Spacer(modifier = Modifier.height(8.dp))
            SystemField(draft.name, { onChange(draft.copy(name = it)) }, "System name", "Cold outreach")

            SectionTitle("1. Output", "The one measurable result you want consistently")
            SystemField(draft.output, { onChange(draft.copy(output = it)) }, "Output", "5 qualified leads booked per week")
            SystemField(
                value = if (draft.weeklyTarget > 0) draft.weeklyTarget.toString() else "",
                onValueChange = { v ->
                    onChange(draft.copy(weeklyTarget = v.filter { it.isDigit() }.take(4).toIntOrNull() ?: 0))
                },
                label = "Weekly target (count)",
                placeholder = "5",
                keyboardType = KeyboardType.Number
            )

            SectionTitle("2. Input", "The cue and resources that let you start without thinking")
            Dropdown(
                label = "Trigger",
                selected = draft.triggerType.category,
                options = TriggerCategory.values().toList(),
                optionLabel = { it.label },
                onSelect = { category ->
                    if (category != draft.triggerType.category) {
                        onChange(draft.copy(triggerType = TriggerType.values().first { it.category == category }))
                    }
                }
            )
            Spacer(modifier = Modifier.height(8.dp))
            Dropdown(
                label = "Type",
                selected = draft.triggerType,
                options = TriggerType.values().filter { it.category == draft.triggerType.category },
                optionLabel = { it.label },
                onSelect = { onChange(draft.copy(triggerType = it)) }
            )
            SystemField(draft.cue, { onChange(draft.copy(cue = it)) }, "Exact cue", draft.triggerType.example)
            SystemField(draft.timeBlock, { onChange(draft.copy(timeBlock = it)) }, "Time block (optional)", "8:30 – 9:15 AM")
            SystemField(draft.materials, { onChange(draft.copy(materials = it)) }, "Materials (optional)", "Pre-verified list of 20 prospects")

            SectionTitle("3. Process", "$MIN_SYSTEM_STEPS to $MAX_SYSTEM_STEPS steps, done the same way every time")
            steps.forEachIndexed { index, step ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(modifier = Modifier.weight(1f)) {
                        SystemField(
                            value = step,
                            onValueChange = { v ->
                                onChange(draft.copy(steps = steps.toMutableList().also { it[index] = v }))
                            },
                            label = "Step ${index + 1}",
                            placeholder = ""
                        )
                    }
                    if (steps.size > MIN_SYSTEM_STEPS) {
                        IconButton(
                            onClick = {
                                onChange(draft.copy(steps = steps.filterIndexed { i, _ -> i != index }))
                            },
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Remove step",
                                tint = MaterialTheme.colors.onSurface.copy(alpha = 0.4f),
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
            if (steps.size < MAX_SYSTEM_STEPS) {
                TextButton(onClick = { onChange(draft.copy(steps = steps + "")) }) {
                    Text("+ Add step")
                }
            }

            SectionTitle("4. Feedback", "Log each output, then review once a week and fix one thing")

            Spacer(modifier = Modifier.height(12.dp))
            if (missing != null) {
                Text(
                    text = missing,
                    style = MaterialTheme.typography.caption,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.5f)
                )
            }
            Row(modifier = Modifier.fillMaxWidth()) {
                TextButton(onClick = onCancel, modifier = Modifier.weight(1f)) {
                    Text("Cancel", color = MaterialTheme.colors.onSurface.copy(alpha = 0.6f))
                }
                Spacer(modifier = Modifier.width(8.dp))
                TextButton(
                    enabled = missing == null,
                    onClick = {
                        onSave(
                            draft.copy(
                                name = draft.name.trim(),
                                output = draft.output.trim(),
                                cue = draft.cue.trim(),
                                timeBlock = draft.timeBlock.trim(),
                                materials = draft.materials.trim(),
                                steps = filledSteps
                            )
                        )
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Text(if (isEdit) "Update" else "Create", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun SectionTitle(title: String, hint: String) {
    Spacer(modifier = Modifier.height(16.dp))
    Text(
        text = title,
        style = MaterialTheme.typography.subtitle2,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colors.primary
    )
    Text(
        text = hint,
        style = MaterialTheme.typography.caption,
        color = MaterialTheme.colors.onSurface.copy(alpha = 0.5f)
    )
    Spacer(modifier = Modifier.height(4.dp))
}

@Composable
private fun SystemField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    placeholder: String,
    keyboardType: KeyboardType = KeyboardType.Text
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label, style = MaterialTheme.typography.caption) },
        placeholder = {
            Text(
                placeholder,
                style = MaterialTheme.typography.body2,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.3f)
            )
        },
        textStyle = MaterialTheme.typography.body2,
        shape = RoundedCornerShape(12.dp),
        colors = TextFieldDefaults.outlinedTextFieldColors(
            focusedBorderColor = MaterialTheme.colors.primary,
            unfocusedBorderColor = MaterialTheme.colors.onSurface.copy(alpha = 0.15f),
            cursorColor = MaterialTheme.colors.primary,
            textColor = MaterialTheme.colors.onSurface
        ),
        keyboardOptions = KeyboardOptions(
            capitalization = KeyboardCapitalization.Sentences,
            keyboardType = keyboardType
        ),
        modifier = Modifier.fillMaxWidth()
    )
}

@Composable
private fun <T> Dropdown(
    label: String,
    selected: T,
    options: List<T>,
    optionLabel: (T) -> String,
    onSelect: (T) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    Box(modifier = Modifier.fillMaxWidth()) {
        OutlinedButton(
            onClick = { expanded = true },
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = "$label: ${optionLabel(selected)}",
                color = MaterialTheme.colors.onSurface,
                modifier = Modifier.weight(1f)
            )
            Icon(Icons.Default.ArrowDropDown, contentDescription = "Choose $label")
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { option ->
                DropdownMenuItem(onClick = {
                    onSelect(option)
                    expanded = false
                }) {
                    Text(optionLabel(option))
                }
            }
        }
    }
}

@Composable
private fun SystemCard(
    system: PomoSystem,
    onLogOutput: () -> Unit,
    onUndoOutput: () -> Unit,
    onReview: (String) -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    val now = System.currentTimeMillis()
    val thisWeek = system.outputsInWeek(now)
    val lastWeek = system.outputsInWeek(now, -1)
    val existedLastWeek = system.createdAt < startOfWeek(now)
    val muted = MaterialTheme.colors.onSurface.copy(alpha = 0.55f)

    // Ticks for the current run through the checklist; cleared when the output is logged.
    var ticked by rememberSaveable(system.steps.size) { mutableStateOf(listOf<Int>()) }
    var expanded by remember { mutableStateOf(false) }
    var reviewing by rememberSaveable { mutableStateOf(false) }
    var note by rememberSaveable { mutableStateOf("") }

    Card(
        backgroundColor = MaterialTheme.colors.surface,
        shape = RoundedCornerShape(16.dp),
        elevation = 1.dp,
        modifier = Modifier.fillMaxWidth().clickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = null
        ) { expanded = !expanded }
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = system.name,
                    style = MaterialTheme.typography.body1,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colors.onSurface,
                    modifier = Modifier.weight(1f)
                )
                if (expanded) {
                    IconButton(onClick = onEdit, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Default.Edit, "Edit system", tint = muted, modifier = Modifier.size(20.dp))
                    }
                    IconButton(onClick = onDelete, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Default.Delete, "Delete system", tint = muted, modifier = Modifier.size(20.dp))
                    }
                }
                Icon(
                    imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = if (expanded) "Collapse" else "Expand",
                    tint = muted,
                    modifier = Modifier.size(24.dp)
                )
            }

            Text(text = system.output, style = MaterialTheme.typography.body2, color = MaterialTheme.colors.onSurface)
            Spacer(modifier = Modifier.height(8.dp))
            LinearProgressIndicator(
                progress = (thisWeek.toFloat() / system.weeklyTarget.coerceAtLeast(1)).coerceIn(0f, 1f),
                color = if (thisWeek >= system.weeklyTarget) MaterialTheme.colors.secondary else MaterialTheme.colors.primary,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = buildString {
                    append("This week: $thisWeek / ${system.weeklyTarget}")
                    if (existedLastWeek) {
                        append("  ·  Last week: $lastWeek")
                        append(if (lastWeek >= system.weeklyTarget) " (hit)" else " (missed)")
                    }
                },
                style = MaterialTheme.typography.caption,
                color = muted
            )

            if (expanded) {
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = "${system.triggerType.category.label} · ${system.triggerType.label}",
                style = MaterialTheme.typography.caption,
                color = MaterialTheme.colors.primary
            )
            Text(text = system.cue, style = MaterialTheme.typography.body2, color = MaterialTheme.colors.onSurface)
            if (system.timeBlock.isNotBlank()) {
                Text(text = "Time block: ${system.timeBlock}", style = MaterialTheme.typography.caption, color = muted)
            }
            if (system.materials.isNotBlank()) {
                Text(text = "Materials: ${system.materials}", style = MaterialTheme.typography.caption, color = muted)
            }

            Spacer(modifier = Modifier.height(8.dp))
            Divider(color = MaterialTheme.colors.onSurface.copy(alpha = 0.08f))
            system.steps.forEachIndexed { index, step ->
                val done = index in ticked
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = done,
                        onCheckedChange = { ticked = if (it) ticked + index else ticked - index },
                        colors = CheckboxDefaults.colors(checkedColor = MaterialTheme.colors.primary)
                    )
                    Text(
                        text = step,
                        fontSize = 15.sp,
                        color = if (done) muted else MaterialTheme.colors.onSurface,
                        textDecoration = if (done) TextDecoration.LineThrough else TextDecoration.None
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                TextButton(onClick = {
                    onLogOutput()
                    ticked = emptyList()
                }) { Text("+1 Output", fontWeight = FontWeight.Bold) }
                TextButton(onClick = onUndoOutput, enabled = thisWeek > 0) { Text("Undo") }
                TextButton(onClick = { reviewing = !reviewing }) {
                    Text(if (system.isReviewDue(now)) "Review due" else "Review")
                }
            }

            if (reviewing) {
                SystemField(
                    value = note,
                    onValueChange = { note = it },
                    label = "What one step or input will you tweak?",
                    placeholder = "Rewrite the weakest template line"
                )
                TextButton(
                    enabled = note.isNotBlank(),
                    onClick = {
                        onReview(note.trim())
                        note = ""
                        reviewing = false
                    }
                ) { Text("Save review") }

                val dateFormat = SimpleDateFormat("d MMM", Locale.getDefault())
                system.reviews.takeLast(5).reversed().forEach { review ->
                    Text(
                        text = "${dateFormat.format(Date(review.dateMillis))}: ${review.note}",
                        style = MaterialTheme.typography.caption,
                        color = muted
                    )
                }
            }
            }
        }
    }
}

@Composable
private fun TemplateLibrary(
    added: Set<String>,
    onAdd: (PomoSystem) -> Unit,
    onDone: () -> Unit
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = "Ready-made systems. Add one, then edit it to fit you.",
            style = MaterialTheme.typography.body2,
            color = MaterialTheme.colors.onBackground.copy(alpha = 0.6f),
            modifier = Modifier.weight(1f)
        )
        TextButton(onClick = onDone) { Text("Done", fontWeight = FontWeight.Bold) }
    }
    Spacer(modifier = Modifier.height(8.dp))
    systemTemplates.forEach { template ->
        val isAdded = template.name in added
        Card(
            backgroundColor = MaterialTheme.colors.surface,
            shape = RoundedCornerShape(16.dp),
            elevation = 1.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(modifier = Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(template.name, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colors.onSurface)
                    Text(template.output, style = MaterialTheme.typography.body2, color = MaterialTheme.colors.onSurface)
                    Text(
                        text = "${template.triggerType.label}: ${template.cue}",
                        style = MaterialTheme.typography.caption,
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.55f)
                    )
                }
                TextButton(enabled = !isAdded, onClick = { onAdd(template) }) {
                    Text(if (isAdded) "Added" else "Add", fontWeight = FontWeight.Bold)
                }
            }
        }
        Spacer(modifier = Modifier.height(10.dp))
    }
}
