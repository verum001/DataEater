package com.dataeater.app

import com.dataeater.app.ui.theme.DataEaterButton
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.key
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.dataeater.app.ui.ReplyBehaviorCard
import com.dataeater.app.ai.ReplyBehavior
import com.dataeater.app.ui.OpenRouterCard
import com.dataeater.app.ai.OpenRouterSettings
import com.dataeater.app.ai.OpenRouterProtocol
import com.dataeater.app.ai.DeviceMemory
import androidx.compose.material3.Checkbox
import androidx.compose.material.icons.filled.Delete
import androidx.compose.foundation.clickable
import com.dataeater.app.ui.ModelDownloadDialog
import com.dataeater.app.ui.ModelDownloadUiState
import com.dataeater.app.ai.LocalEngineFactory
import com.dataeater.app.ai.ModelCatalog
import com.dataeater.app.ai.ModelDownloads
import com.dataeater.app.ai.MoeModel
import com.dataeater.app.ai.StreamedMoeAiEngine
import com.dataeater.app.ai.ModelFiles
import com.dataeater.app.data.DatabaseFiles
import com.dataeater.app.data.DatabaseLock
import com.dataeater.app.ui.theme.Appearance
import com.dataeater.app.ui.theme.DataEaterCard
import com.dataeater.app.ui.theme.TextSize
import com.dataeater.app.ui.theme.DataEaterGap

/** Settings navigation and model/database controls. */

/** Everything the screen needs, gathered in one place. */
data class SettingsState(
    // --- database ------------------------------------------------------
    val databaseName: String,
    val databaseDetail: String,
    val databaseIsLocked: Boolean,

    /** Every database the user could switch to, the demo included. */
    val databases: List<DatabaseFiles.DatabaseFile>,

    /** Which one is selected. */
    val selectedDatabase: String,

    val lockStatuses: Map<String, DatabaseLock.Status>,
    val onChooseDatabase: (String) -> Unit,
    val onRescanDatabases: () -> Unit,
    val onDeleteDatabase: (DatabaseFiles.DatabaseFile) -> Unit,
    val databaseStatus: String,
    val isDatabaseBusy: Boolean,

    // --- model ---------------------------------------------------------
    val models: List<ModelFiles.ModelFile>,
    val loadedModelName: String?,
    val aiStatus: String,
    val isBusy: Boolean,
    val isModelBusy: Boolean,
    val deviceInfo: DeviceMemory.Info,

    val hasStorageAccess: Boolean,
    val onGrantStorageAccess: () -> Unit,
    val onRescanModels: () -> Unit,
    val onLoadModel: (ModelFiles.ModelFile) -> Unit,
    val onDeleteModel: (ModelFiles.ModelFile) -> Unit,
    val download: ModelDownloads.State,
    val onDownloadModel: (ModelCatalog.Entry) -> Unit,
    val onCancelDownload: () -> Unit,

    // --- processor -----------------------------------------------------
    val preferGpu: Boolean,
    val onPreferGpuChange: (Boolean) -> Unit,

    // --- appearance ----------------------------------------------------
    val appearance: Appearance,
    val onAppearanceChange: (Appearance) -> Unit,

    // --- text size -----------------------------------------------------
    val textSize: TextSize,
    val onTextSizeChange: (TextSize) -> Unit,

    // --- measured, not claimed ------------------------------------------
    /**
     * How long the model took to load, in seconds, or null if it has not.
     *
     * Measured on this phone, not looked up. It varies enormously between
     * devices, and the number is only useful because it is this device's.
     */
    val loadSeconds: Double?,

    /** How long the last answer took, in seconds. */
    val answerSeconds: Double?,

    /** How much memory the app is using, in megabytes. */
    val memoryMegabytes: Int?,

    /** Which backend the model actually ran on, which may not be the one asked for. */
    val backendInUse: String?,
    val replyBehavior: ReplyBehavior = ReplyBehavior(),
    val onReplyBehaviorChange: (ReplyBehavior) -> Unit = {},
    val openRouter: OpenRouterSettings = OpenRouterSettings(),
    val onlineActive: Boolean = false,
    val onUseOpenRouter: (String, OpenRouterProtocol.Model, Boolean) -> Unit = { _, _, _ -> },
    val onUseLocal: () -> Unit = {},
    val onRemoveOpenRouterKey: () -> Unit = {},
    val onCreateDatabase: () -> Unit = {},
    val onBenchmark: () -> Unit = {},
    val onActionPacks: () -> Unit = {},
    val onHelp: () -> Unit = {},
    val onDownloadDatabases: () -> Unit = {},
)

private enum class SettingsPage(val title: String) { MAIN("Settings"), MODEL("Model settings") }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(state: SettingsState, onBack: () -> Unit) {
    var page by rememberSaveable { mutableStateOf(SettingsPage.MAIN) }
    fun goBack() { page = when (page) {
        else -> SettingsPage.MAIN
    } }
    BackHandler(enabled = page != SettingsPage.MAIN) { goBack() }
    var getModels by remember { mutableStateOf(false) }
    if (getModels) ModelDownloadDialog(ModelDownloadUiState(
        state.models, state.download, state.deviceInfo, state.isBusy, state.hasStorageAccess,
        state.onDownloadModel, state.onCancelDownload, state.onLoadModel, state.loadedModelName), onDismiss = { getModels = false })

    val pageScroll = key(page) { rememberScrollState() }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(page.title) },
                navigationIcon = {
                    IconButton(onClick = { if (page == SettingsPage.MAIN) onBack() else goBack() }) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                        )
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(pageScroll)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(DataEaterGap),
        ) {
            when (page) {
                SettingsPage.MODEL -> {
                    ModelManagementContent(state, onDownloadModels = { getModels = true })
                    OpenRouterCard(state.openRouter, state.onlineActive, state.isBusy || state.isDatabaseBusy,
                        state.onUseOpenRouter, state.onUseLocal, state.onRemoveOpenRouterKey)
                    ReplyBehaviorCard(state.replyBehavior, state.isBusy || state.isDatabaseBusy, state.onReplyBehaviorChange)
                    ProcessorCard(state)
                    StatusCard(state)
                }
                SettingsPage.MAIN -> {
                    SettingsDestination("Model settings", "Manage models, AI connection and reply behaviour") { page = SettingsPage.MODEL }
                    SettingsDestination("Pack settings", "Manage packs, creation and private keys") { state.onActionPacks() }
            ExecutionCard(state)
            DataEaterButton(onClick = state.onBenchmark, enabled = !state.isBusy && !state.isDatabaseBusy,
                modifier = Modifier.fillMaxWidth()) { Text("Start benchmark") }
            SettingsDestination("Help", "") { state.onHelp() }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// 1. Model selection
// ---------------------------------------------------------------------------

/** A navigation row opens a full screen, with no inline expansion. */
@Composable
private fun SettingsDestination(title: String, detail: String, onClick: () -> Unit) {
    DataEaterButton(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Text(title, modifier = Modifier.weight(1f))
        Text("›", modifier = Modifier.padding(start = 8.dp))
    }
}

@Composable
private fun ModelManagementContent(state: SettingsState, onDownloadModels: () -> Unit) {
    when {
        !state.hasStorageAccess -> PermissionNeeded(state)
        state.models.isEmpty() -> NoModelsYet(state)
        else -> LoadableModels(state)
    }
    DataEaterButton(onClick = onDownloadModels, modifier = Modifier.fillMaxWidth()) { Text("Download models") }
    Text("For GGUF, copy a complete text model to the DataEater folder and tap Refresh. SafeTensors and split files need conversion first.", style = MaterialTheme.typography.bodySmall)
    DataEaterButton(onClick = state.onRescanModels, enabled = !state.isBusy) { Text("Refresh") }
    if (state.download.active) {
        LinearProgressIndicator(progress = { state.download.progress }, modifier = Modifier.fillMaxWidth())
        Text(state.download.message, style = MaterialTheme.typography.bodySmall)
    }
    if (state.aiStatus.isNotBlank()) StatusLine(state.aiStatus, isRunning = state.isModelBusy)
}

@Composable
private fun PermissionNeeded(state: SettingsState) {
    Text(
        text = "DataEater needs permission to read its folder.",
        style = MaterialTheme.typography.bodyMedium,
    )
    Row(
        modifier = Modifier.padding(top = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        DataEaterButton(onClick = state.onGrantStorageAccess, enabled = !state.isBusy) { Text("Grant access") }
        DataEaterButton(onClick = state.onRescanModels) {
            Text("I have granted it")
        }
    }
}

@Composable
private fun NoModelsYet(state: SettingsState) {
    Text(
        text = "No models found.",
        style = MaterialTheme.typography.bodyMedium,
    )
    Text(
        text = "Model folder: ${ModelFiles.modelDirectory().absolutePath}",
        modifier = Modifier.padding(top = 4.dp),
        style = MaterialTheme.typography.bodySmall,
        fontFamily = FontFamily.Monospace,
    )
    DataEaterButton(
        onClick = state.onRescanModels,
        modifier = Modifier.padding(top = 8.dp),
    ) { Text("Scan again") }
}

/**
 * The models the user can load or delete, with actions on the right.
 *
 * A list rather than a dropdown, on purpose. Two models can differ by more
 * than a gigabyte, and one may not fit this phone at all. A dropdown hides
 * that; a list shows the size and the reason a model cannot be used, which is
 * information the user needs *before* choosing, not as a failure afterwards.
 */
@Composable
private fun LoadableModels(state: SettingsState) {
    var pendingDelete by remember { mutableStateOf<ModelFiles.ModelFile?>(null) }
    pendingDelete?.let { model ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("Delete model?") },
            text = {
                Text(
                    "Delete ${model.file.name} (${model.sizeInMegabytes} MB) from this phone? " +
                        "Other apps using this file will lose access. " +
                        "You will need to copy the file back to use it again." +
                        if (model.displayName == state.loadedModelName) {
                            " The loaded model will be closed first."
                        } else "",
                )
            },
            confirmButton = {
                DataEaterButton(
                    enabled = !state.isBusy,
                    onClick = {
                        pendingDelete = null
                        state.onDeleteModel(model)
                    },
                ) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                DataEaterButton(onClick = { pendingDelete = null }) { Text("Cancel") }
            },
        )
    }
    DataEaterCard(modifier = Modifier.fillMaxWidth()) {
      Column(modifier = Modifier.padding(16.dp)) {
        Text(
            text = "Available models (${state.models.size})",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        for (model in state.models) {
            val isLoaded = model.displayName == state.loadedModelName
            val verdict = DeviceMemory.verdict(
                model.sizeInMegabytes.toInt(),
                state.deviceInfo,
            )
            val moe = MoeModel.find(model.file.name)
            val canLoad = if (StreamedMoeAiEngine.isModel(model.file)) StreamedMoeAiEngine.supportedDevice() && !state.deviceInfo.isLowMemory && state.deviceInfo.availableMegabytes >= (moe?.baseline?.minimumMiB ?: 2048) else verdict != DeviceMemory.Verdict.TOO_LARGE

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // weighted and shrinkable: a model file name can be very long,
                // and an unconstrained one pushes its own Load button off the
                // right edge of the screen.
                Column(modifier = Modifier.weight(1f).clickable(enabled = !state.isBusy && canLoad) { state.onLoadModel(model) }) {
                    Text(
                        text = model.displayName,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = if (isLoaded) FontWeight.Bold else FontWeight.Normal,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "${model.sizeInMegabytes} MB" +
                            if (isLoaded) "  ·  loaded" else "",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                    )
                    if (moe == MoeModel.LFM2) {
                        Text("Experimental LFM2 · CPU · needs 3 GiB available RAM. Automatically uses a 1.5 GiB expert cache when memory allows. Check answers against the source.", style = MaterialTheme.typography.labelSmall)
                    } else if (moe == MoeModel.QWEN4) {
                        Text("Experimental CPU streaming · storage-backed experts · needs 3.5 GB free RAM. Chat and local indexing. Up to 768 reply tokens.", style = MaterialTheme.typography.labelSmall)
                    } else if (StreamedMoeAiEngine.isModel(model.file)) {
                        Text("Experimental GGUF · CPU. Checks architecture and RAM on load. Dense models must fit in memory. Compatible MoE models can stream experts.", style = MaterialTheme.typography.labelSmall)
                    } else if (verdict != DeviceMemory.Verdict.COMFORTABLE) {
                        Text(
                            text = DeviceMemory.explain(
                                verdict,
                                model.sizeInMegabytes.toInt(),
                                state.deviceInfo,
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = if (canLoad) {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            } else {
                                MaterialTheme.colorScheme.error
                            },
                        )
                    }
                }

                Spacer(Modifier.width(8.dp))

                Checkbox(checked = isLoaded, onCheckedChange = { use -> if (use) state.onLoadModel(model) }, enabled = !state.isBusy && canLoad)
                IconButton(onClick = { pendingDelete = model }, enabled = !state.isBusy) {
                    Icon(Icons.Filled.Delete, contentDescription = "Delete ${model.displayName}", tint = MaterialTheme.colorScheme.error)
                }
            }

            if (moe == MoeModel.QWEN4 && StreamedMoeAiEngine.supportedDevice()) {
                val context = androidx.compose.ui.platform.LocalContext.current
                var cache by remember { mutableStateOf(LocalEngineFactory.cacheEnabled(context)) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Use 1.5 GiB expert cache", Modifier.weight(1f))
                    androidx.compose.material3.Switch(cache, { enabled ->
                        cache = enabled
                        LocalEngineFactory.enableCache(context, enabled)
                    }, enabled = !state.isModelBusy)
                }
                Text("Experimental. Applies on next load to chat and local indexing. Below 7.5 GiB available RAM the app starts without a cache. Speed depends on the device.",
                    style = MaterialTheme.typography.bodySmall)
            }
            if (model != state.models.last()) {
                HorizontalDivider(
                    modifier = Modifier.padding(top = 10.dp),
                    color = MaterialTheme.colorScheme.outlineVariant,
                )
            }
        }
    }
    }
}

// ---------------------------------------------------------------------------
// 3. Where it runs
// ---------------------------------------------------------------------------

@Composable
private fun ProcessorCard(state: SettingsState) {
    DataEaterCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            SectionTitle("Processor")
            if (!state.onlineActive) {

            // A segmented pair rather than two loose buttons: the choice is
            // between two options, and they should look like one control.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ProcessorChoice(
                    label = "CPU",
                    selected = !state.preferGpu,
                    modifier = Modifier.weight(1f),
                    onClick = { state.onPreferGpuChange(false) },
                )
                ProcessorChoice(
                    label = "GPU",
                    selected = state.preferGpu,
                    modifier = Modifier.weight(1f),
                    onClick = { state.onPreferGpuChange(true) },
                )
            }

            Text(
                text = "Load the model again after changing this.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )

            HorizontalDivider(
                modifier = Modifier.padding(vertical = 12.dp),
                color = MaterialTheme.colorScheme.outlineVariant,
            )

            }

            else Text("Online AI runs on the provider's servers.", style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun ExecutionCard(state: SettingsState) {
    DataEaterCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            // --- appearance, directly under the processor ---------------
            Text(text = "Appearance", style = MaterialTheme.typography.labelLarge)

            AdaptiveChoices(
                labels = listOf("System", "Light", "Dark"),
                selectedIndex = state.appearance.ordinal,
                onChoose = { state.onAppearanceChange(Appearance.entries[it]) },
            )

            HorizontalDivider(
                modifier = Modifier.padding(vertical = 12.dp),
                color = MaterialTheme.colorScheme.outlineVariant,
            )

            // --- text size, under the appearance ------------------------
            Text(text = "Text size", style = MaterialTheme.typography.labelLarge)

            AdaptiveChoices(
                labels = TextSize.entries.map { it.label },
                selectedIndex = state.textSize.ordinal,
                onChoose = { state.onTextSizeChange(TextSize.entries[it]) },
            )


        }
    }
}

/** Fit choices to measured text, including Android's system font scaling. */
@Composable
private fun AdaptiveChoices(labels: List<String>, selectedIndex: Int, onChoose: (Int) -> Unit) {
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.labelLarge
    val textWidth = labels.maxOf { measurer.measure(it, style, softWrap = false, maxLines = 1).size.width }
    // Match the shared button's 12 dp padding on each side and minimum width.
    val minimumWidth = maxOf(88.dp, with(density) { textWidth.toDp() } + 26.dp)
    BoxWithConstraints(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        val columns = ((maxWidth.value + 8f) / (minimumWidth.value + 8f))
            .toInt().coerceIn(1, labels.size)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            labels.indices.toList().chunked(columns).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { index ->
                        ProcessorChoice(labels[index], selectedIndex == index, Modifier.weight(1f)) {
                            onChoose(index)
                        }
                    }
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
private fun ProcessorChoice(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    DataEaterButton(onClick = onClick, selected = selected, modifier = modifier) {
        Text(label, textAlign = TextAlign.Center, style = MaterialTheme.typography.labelLarge, maxLines = 1, softWrap = false)
    }
}

// ---------------------------------------------------------------------------
// 4. What is happening right now
// ---------------------------------------------------------------------------

/**
 * Status: what the phone is actually doing, measured rather than claimed.
 *
 * WHY THIS REPLACED A SUMMARY OF THE SETTINGS
 * ------------------------------------------
 * The old card repeated the three settings that were already on screen two
 * cards above: database, model, processor. Reading it told you what you had
 * already chosen, which is not status.
 *
 * What a technician actually wants to know is whether this is going to be
 * usable *here*: how long until the model is ready, how long an answer takes,
 * how much memory it is costing, and whether it really landed on the GPU they
 * selected. Those are all measured on the phone and logged to `logcat`.
 *
 * "—" for anything not measured yet, rather than a plausible-looking guess.
 * A speed figure nobody measured is worse than no speed figure.
 */
@Composable
private fun StatusCard(state: SettingsState) {
    DataEaterCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            SectionTitle("Status")
            Spacer(Modifier.height(4.dp))

            StatusRow("Model loaded", state.loadedModelName ?: "No model")
            StatusRow("Running on", state.backendInUse ?: "—")
            StatusRow("Load time", formatSeconds(state.loadSeconds))
            StatusRow("Last answer", formatSeconds(state.answerSeconds))
            StatusRow("Memory in use", formatMemory(state.memoryMegabytes))

            if (state.loadSeconds != null && state.loadSeconds > 0) {
                Text(
                    text = "Measured on this phone. The chosen processor is " +
                        "applied when a model is loaded.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        }
    }
}

/**
 * A measured time in seconds, or "—" if there is not a usable measurement.
 *
 * The guard on negative values is not decoration. A phone's clock can step
 * backwards mid-measurement, and "-2.1 s" on a status card reads as a real
 * measurement rather than as a fault. A dash says "not known", which is the
 * truth. Locked in by `SettingsFormattingTest`.
 */
internal fun formatSeconds(value: Double?): String =
    if (value == null || value < 0.0) "—" else "%.1f s".format(value)

/** A measured amount of memory in megabytes. Zero is a real measurement. */
internal fun formatMemory(value: Int?): String =
    if (value == null || value < 0) "—" else "$value MB"

/**
 * One status line: a label on the left, a measured value on the right.
 *
 * The value is monospaced so the digits line up between rows. Reading a column
 * of numbers that jitters sideways is measurably slower than reading one that
 * does not, and this is a card of numbers.
 */
@Composable
private fun StatusRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.End,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Bold,
    )
}

/**
 * The collapsed row, which is also the button that opens the area.
 *
 * Tapping anywhere on the row opens the list, because a row this wide with a
 * small chevron at the end is not an obvious target otherwise.
 *
 * The value is bold and coloured with the accent, because it is the part the
 * user is checking.
 */
@Composable
private fun ChooserHeader(
    icon: ImageVector,
    label: String,
    value: String,
    detail: String,
    isOpen: Boolean,
    onClick: () -> Unit,
    valueColour: Color = MaterialTheme.colorScheme.primary,
) {
    Surface(
        onClick = onClick,
        color = Color.Transparent,
        shape = MaterialTheme.shapes.small,
        modifier = Modifier.fillMaxWidth(),
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val stacked = maxWidth < 260.dp ||
                (maxWidth < 480.dp && LocalDensity.current.fontScale > 1.3f)
            if (stacked) {
                Column(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(24.dp))
                        Text(label, style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f).padding(horizontal = 12.dp))
                        Icon(if (isOpen) Icons.Filled.KeyboardArrowUp else Icons.Filled.ArrowDropDown,
                            contentDescription = if (isOpen) "Close $label" else "Change $label",
                            modifier = Modifier.size(24.dp))
                    }
                    Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold,
                        color = valueColour, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(detail, style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2,
                        overflow = TextOverflow.Ellipsis)
                }
            } else {
                Row(
                    modifier = Modifier.padding(vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        icon,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(24.dp),
                    )
                    // Both halves weighted, neither allowed to grow without bound.
                    // Without this the value - a database name, which can be
                    // arbitrarily long - takes the whole row and squeezes the label
                    // down to one character per line. That is not a theoretical worry:
                    // it is exactly what this screen did the first time it ran.
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(start = 12.dp, end = 4.dp),
                    ) {
                        Text(text = label, style = MaterialTheme.typography.bodyMedium)
                        Text(
                            text = detail,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        horizontalAlignment = Alignment.End,
                    ) {
                        Text(
                            text = value,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Bold,
                            color = valueColour,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.End,
                        )
                    }
                    // The chevron turns when the area is open, so the row still says
                    // what it will do once it is tapped again.
                    Icon(
                        if (isOpen) Icons.Filled.KeyboardArrowUp else Icons.Filled.ArrowDropDown,
                        contentDescription = if (isOpen) "Close $label" else "Change $label",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(24.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun StatusLine(text: String, isRunning: Boolean) {
    Row(
        modifier = Modifier.padding(top = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (isRunning) {
            CircularProgressIndicator(
                modifier = Modifier.size(14.dp),
                strokeWidth = 2.dp,
                color = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.width(8.dp))
        }
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
