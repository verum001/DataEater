package com.dataeater.app.builder

import com.dataeater.app.ui.theme.DataEaterButton
import android.Manifest
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BuilderScreen(model: BuilderViewModel, canUseDatabase: Boolean, onDatabaseReady: (File) -> Unit, onBack: () -> Unit) {
    val state = model.state
    var encrypted by rememberSaveable { mutableStateOf(false) }
    var optimise by rememberSaveable { mutableStateOf(false) }
    var showCheck by rememberSaveable { mutableStateOf(false) }
    var pageNumber by rememberSaveable { mutableStateOf("1") }
    var checkModel by rememberSaveable { mutableStateOf(LocalPageCheck.Model.GEMMA) }
    var checking by rememberSaveable { mutableStateOf(false) }
    var setup by remember { mutableStateOf(false) }
    var notice by rememberSaveable { mutableStateOf(false) }
    var exportingZip by rememberSaveable { mutableStateOf(false) }
    var remove by remember { mutableStateOf<PublisherVault.Item?>(null) }
    var licence by remember { mutableStateOf<PublisherVault.Item?>(null) }
    var backup by remember { mutableStateOf<PublisherVault.Item?>(null) }
    var request by rememberSaveable { mutableStateOf("") }
    var expiry by rememberSaveable { mutableStateOf("never") }
    val files = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { if (it.isNotEmpty()) model.documents(it) }
    val restore = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { if (it != null) model.restoreVaultBackup(it) }
    val review = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
        if (it != null) model.importReview(it)
    }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val pending = model.pendingExport; model.pendingExport = null
        if (uri != null && pending != null) model.export(uri, pending.file, pending.item, pending.reviewId, pending.prompt)
    }
    fun save(file: File) { model.pendingExport = BuilderViewModel.Export(file = file); export.launch(file.name) }
    val notification = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    fun create(continued: Boolean) {
        if (!canUseDatabase) return
        if (Build.VERSION.SDK_INT >= 33) notification.launch(Manifest.permission.POST_NOTIFICATIONS)
        checking = false; notice = true; exportingZip = optimise && !continued
        model.createSimple(encrypted, optimise, continued)
    }
    BackHandler(onBack = onBack)
    if (setup) AlertDialog(onDismissRequest = { setup = false }, title = { Text("Create secret key vault?") },
        text = { Text("Private database keys will be encrypted and stored inside DataEater using Android's key store. Save a secure key backup: uninstalling the app removes keys stored only here.") },
        confirmButton = { DataEaterButton(onClick = { setup = false; encrypted = true; model.setupVault() }) { Text("Create vault") } },
        dismissButton = { DataEaterButton(onClick = { setup = false }) { Text("Cancel") } })
    remove?.let { item -> AlertDialog(onDismissRequest = { remove = null }, title = { Text("Remove saved key?") },
        text = { Text("Remove the stored key for ${item.name}? The database stays on the phone. Without a key backup you cannot issue new licences for it.") },
        confirmButton = { DataEaterButton(onClick = { remove = null; model.removeKey(item) }) { Text("Remove") } },
        dismissButton = { DataEaterButton(onClick = { remove = null }) { Text("Cancel") } }) }
    backup?.let { item -> AlertDialog(onDismissRequest = { backup = null }, title = { Text("Save private key backup?") },
        text = { Text("The backup contains the database content key and its signing key. Keep it private; never send it with the database or optimisation ZIP.") },
        confirmButton = { DataEaterButton(onClick = {
            backup = null; model.prepareVaultBackup(item) { file -> save(file) }
        }) { Text("Save backup") } }, dismissButton = { DataEaterButton(onClick = { backup = null }) { Text("Cancel") } }) }
    licence?.let { item -> AlertDialog(onDismissRequest = { if (!state.busy) licence = null }, title = { Text("Licence key: ${item.name}") },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(request, { request = it }, label = { Text("Phone request code") }, enabled = !state.busy)
            OutlinedTextField(expiry, { expiry = it }, label = { Text("Expiry (never, 30d, or YYYY-MM-DD)") }, enabled = !state.busy)
            Text(state.status)
            state.result?.file?.takeIf { it.extension == "lic" }?.let { file ->
                DataEaterButton(onClick = { save(file) }, enabled = !state.busy) { Text("Save licence key") }
            }
        } }, confirmButton = { DataEaterButton(onClick = { model.licenceFor(item, request, expiry) }, enabled = !state.busy && request.isNotBlank()) { Text("Generate") } },
        dismissButton = { DataEaterButton(onClick = { licence = null }, enabled = !state.busy) { Text("Done") } }) }
    if (notice) Dialog(onDismissRequest = { notice = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().padding(24.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(if (checking) "Local page check" else if (exportingZip) "Optimisation ZIP" else if (state.busy) "Creating database" else "Database preparation", style = MaterialTheme.typography.headlineMedium)
                if (checking) Text("Keep DataEater open while checking. The document stays on your phone.")
                else if (exportingZip) Text("ZIPs contain unencrypted source material. You decide whether to share it.")
                else Text("Your pack will be saved in /sdcard/DataEater. You can leave this screen while it builds.")
                if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(state.status)
                if (!state.busy) state.result?.let {
                    Text(it.text)
                    if (!checking) it.pages?.let { pages ->
                        Text("Kept ${pages.kept} of ${pages.total} pages. Close this window to see the page review.")
                    }
                }
                DataEaterButton(onClick = { notice = false }) { Text(if (state.busy && checking) "Hide progress" else if (state.busy) "Continue in background" else "Done") }
                if (state.busy) DataEaterButton(onClick = model::cancel) { Text("Cancel process") }
            }
        }
    }
    Scaffold(topBar = { TopAppBar(title = { Text("Create knowledge pack") }, navigationIcon = {
        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
    }) }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).imePadding().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedTextField(state.fields["name"].orEmpty(), { model.field("name", it) }, label = { Text("Name") }, enabled = !state.busy, modifier = Modifier.fillMaxWidth())
            DataEaterButton(onClick = { files.launch(arrayOf("application/pdf", "text/plain", "text/markdown", "application/octet-stream")) }, enabled = !state.busy, modifier = Modifier.fillMaxWidth()) { Text("Choose files") }
            state.inputs.forEach { input -> Row(Modifier.fillMaxWidth()) {
                Text(input.name, Modifier.weight(1f)); DataEaterButton(onClick = { model.removeInput(input.uri) }, enabled = !state.busy) { Text("Remove") }
            } }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Encrypt", Modifier.padding(top = 12.dp))
                Switch(encrypted, { if (it && !state.vaultReady) setup = true else encrypted = it }, enabled = !state.busy, modifier = Modifier.semantics { contentDescription = "Encrypt" })
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Optimise with LLM", Modifier.padding(top = 12.dp))
                Switch(optimise, { optimise = it }, enabled = !state.busy, modifier = Modifier.semantics { contentDescription = "Optimise with LLM" })
            }
            if (optimise) {
                Text("For searchable images, choose one PDF with up to 64 readable pages and turn off Encrypt. DataEater splits longer jobs into ZIPs of up to 12 pages. Other files use standard text review.")
                Text("ZIPs contain unencrypted source material even if Encrypt is on. Nothing is uploaded automatically.")
            } else {
                Text("Create a searchable text pack on this phone. Images stay in the original documents.")
            }
            BuilderOcrSettings(model)
            TextButton(onClick = { showCheck = !showCheck }, enabled = !state.busy) {
                Text(if (showCheck) "Hide page check" else "Check a page with local AI")
            }
            if (showCheck) {
                Text("Choose one file. Check its extracted text before creating a pack. AI can miss errors and cannot see diagrams. Nothing is changed or uploaded.")
                OutlinedTextField(pageNumber, { value ->
                    if (value.length <= 5 && value.all { it in '0'..'9' }) pageNumber = value
                }, label = { Text("Source page number") }, singleLine = true, enabled = !state.busy)
                LocalPageCheck.Model.values().forEach { option ->
                    FilterChip(selected = checkModel == option, onClick = { checkModel = option },
                        enabled = !state.busy, label = { Text(option.label) })
                }
                val page = pageNumber.toIntOrNull() ?: 0
                DataEaterButton(onClick = {
                    if (Build.VERSION.SDK_INT >= 33) notification.launch(Manifest.permission.POST_NOTIFICATIONS)
                    checking = true
                    notice = true
                    model.checkPage(page, checkModel)
                }, enabled = !state.busy && canUseDatabase && page in 1..10000 && state.inputs.size == 1) {
                    Text("Check page offline")
                }
            }
            if (!canUseDatabase) Text("Grant storage access in Settings to save in the DataEater folder.")
            val named = state.fields["name"].orEmpty().isNotBlank()
            val ready = !state.busy && canUseDatabase
            DataEaterButton(onClick = { create(false) },
                enabled = ready && named && state.inputs.isNotEmpty() && (optimise || !encrypted || state.vaultReady),
                modifier = Modifier.fillMaxWidth()) { Text(if (optimise) "Prepare optimisation ZIP" else "Create") }
            if (optimise) {
                HorizontalDivider()
                Text("Already have a result?", fontWeight = FontWeight.Bold)
                Text("Choose the AI reply on the phone that prepared the ZIP. Existing text and illustrated ZIPs also work.")
                DataEaterButton(onClick = { review.launch(arrayOf("application/zip", "application/octet-stream")) },
                    enabled = !state.busy, modifier = Modifier.fillMaxWidth()) { Text("Choose optimised ZIP") }
                state.reviews.filter { it.pending != null }.forEach { job ->
                    Text("${job.name} · ${job.id.take(8)} · ${job.pending}")
                }
                val imported = state.imported
                val illustrated = state.illustratedReturn
                if (imported != null) {
                    if (illustrated) {
                        Text("Illustrated pack · ${imported.name}")
                        Text(if (encrypted) "Turn off Encrypt to continue. Illustrated packs cannot be encrypted."
                            else "This pack will be saved without encryption using the pack name shown above.")
                    } else {
                        Text("Text pack · ${imported.name}")
                        if (!named) Text("Enter a name above to continue.")
                    }
                }
                DataEaterButton(onClick = { create(true) },
                    enabled = canUseDatabase && state.canContinue(encrypted),
                    modifier = Modifier.fillMaxWidth()) { Text("Continue after optimisation") }
            }
            if (state.busy) { LinearProgressIndicator(Modifier.fillMaxWidth()); Text(state.status); DataEaterButton(onClick = { notice = true }) { Text("Show process") } }
            else { Text(state.status); state.result?.let { result ->
                Text(result.text)
                result.pages?.let { pages ->
                    PageOverview(pages, result.originalInputs.isNotEmpty() && canUseDatabase, checkModel,
                        { checkModel = it }, result.batchNotes, result.batchLabel, {
                            if (Build.VERSION.SDK_INT >= 33) notification.launch(Manifest.permission.POST_NOTIFICATIONS)
                            checking = true
                            notice = true
                            model.checkFlagged(checkModel)
                        }) { row ->
                        if (Build.VERSION.SDK_INT >= 33) notification.launch(Manifest.permission.POST_NOTIFICATIONS)
                        checking = true
                        notice = true
                        model.checkPage(row.page, checkModel, row)
                    }
                }
                result.batchReport?.let { report ->
                    DataEaterButton(onClick = { save(report) }) { Text("Save all page checks") }
                }
                result.checkReport?.let { report ->
                    DataEaterButton(onClick = { save(report) }) { Text("Save page check") }
                }
                result.quality?.let { report -> DataEaterButton(onClick = { save(report) }) { Text("Save quality report") } }
                result.parts.forEach { part ->
                    TextButton(onClick = { save(part) }) { Text("Save ${part.name} elsewhere") }
                }
                result.file?.let { file ->
                    if (file.extension == "dataeater") DataEaterButton(onClick = { onDatabaseReady(file) }) { Text("Use database") }
                    else if (file.extension == "zip") DataEaterButton(onClick = { save(file) }) { Text("Save optimisation ZIP elsewhere") }
                }
            } }
            HorizontalDivider()
            Text("Secret key vault", fontWeight = FontWeight.Bold)
            val keys = state.keys.filter { it.kind == "content" }
            if (keys.isEmpty()) Text("No private database keys stored.")
            for (item in keys) {
                DataEaterButton(onClick = { request = ""; model.clearResult(); licence = item }, enabled = !state.busy) { Text(item.name.let { if (it.endsWith(".dataeater")) it else "$it.dataeater" }) }
                Row { DataEaterButton(onClick = { backup = item }, enabled = !state.busy) { Text("Backup") }; DataEaterButton(onClick = { remove = item }, enabled = !state.busy) { Text("Remove key") } }
            }
            DataEaterButton(onClick = { restore.launch(arrayOf("application/json", "application/octet-stream")) }, enabled = !state.busy) { Text("Restore key backup") }
        }
    }
}

@Composable
private fun PageOverview(
    summary: PageSummary,
    canCheck: Boolean,
    selected: LocalPageCheck.Model,
    select: (LocalPageCheck.Model) -> Unit,
    notes: Map<PageSummary.Row, String>,
    batchLabel: String,
    batch: () -> Unit,
    check: (PageSummary.Row) -> Unit
) {
    var start by remember(summary) { mutableIntStateOf(0) }
    val end = minOf(start + 5, summary.rows.size)
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Page review", style = MaterialTheme.typography.titleLarge)
            Text("Kept ${summary.kept} of ${summary.total} pages · Skipped ${summary.total - summary.kept}")
            Text("Compare important details with the original. These checks can miss errors.")
            if (summary.rows.isNotEmpty()) {
                Text("Pages to check · ${start + 1}–$end of ${summary.rows.size}", fontWeight = FontWeight.Bold)
                if (canCheck) {
                    Text("Check one page or all flagged pages offline. The model reads text only. Your database stays unchanged.")
                    LocalPageCheck.Model.values().forEach { option ->
                        FilterChip(selected = selected == option, onClick = { select(option) },
                            label = { Text(option.label) })
                    }
                    Text("Keep DataEater open. Stopping a review discards its unfinished report.")
                    DataEaterButton(onClick = batch, modifier = Modifier.fillMaxWidth()) {
                        Text("Check all flagged pages (${summary.rows.size})")
                    }
                }
                if (batchLabel.isNotEmpty()) Text(batchLabel)
                for (i in start until end) {
                    val row = summary.rows[i]
                    HorizontalDivider()
                    Text("File ${row.source + 1} · ${row.filename}", style = MaterialTheme.typography.bodySmall)
                    Text("Page ${row.page} · ${row.reasons.joinToString(" · ")}")
                    notes[row]?.let { Text(it) }
                    if (canCheck) {
                        TextButton(onClick = { check(row) }) { Text("Check page ${row.page} offline") }
                    }
                }
                if (start > 0) TextButton(onClick = { start -= 5 }) { Text("Previous pages") }
                if (end < summary.rows.size) TextButton(onClick = { start = end }) { Text("Next pages") }
            }
        }
    }
}
