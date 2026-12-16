package com.dataeater.app.actions

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import kotlinx.coroutines.NonCancellable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.dataeater.app.ai.AnswerMode
import com.dataeater.app.ai.LiteRtAiEngine
import com.dataeater.app.ocr.OcrLanguage
import com.dataeater.app.ui.theme.DataEaterButton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject

/** Headless pack runtime. The only chat surface/composer is the ordinary ChatScreen. */
data class PackChatBinding(val busy: Boolean, val status: String, val revision: String,
    val hasWidgets: Boolean, val start: com.dataeater.app.modules.PackUi.Card,
    val send: (String) -> Unit, val widgets: @Composable () -> Unit)

@Composable
fun ActionPackRuntime(localEngine: LiteRtAiEngine?, module: com.dataeater.app.modules.Modules.Definition,
    knowledge: com.dataeater.app.data.DatabaseReader.OpenedDatabase? = null,
    sessionId: String,
    onMessage: (String, Boolean) -> Boolean, onBusyChanged: (Boolean) -> Unit,
    ensureLocalModel: suspend () -> LiteRtAiEngine? = { localEngine },
    content: @Composable (PackChatBinding) -> Unit) {
    val context = LocalContext.current
    val reviewTool = module.ui?.fileReview
    val fileReview = reviewTool != null
    val guidedSort = fileReview
    val packText = remember(module.fingerprint) { requireNotNull(module.actionText) }
    val pack = remember(module.fingerprint) { requireNotNull(module.pack()) }
    val folderStore = remember(module.id) { SorterFolderStore(context, if (fileReview) "${module.id}.file-sorter" else module.id) }
    val ensureEngine by rememberUpdatedState(ensureLocalModel)
    var repeatPlan by remember { mutableStateOf<RepeatSortPlanning.Plan?>(null) }
    var batchChecked by remember { mutableStateOf<Set<String>>(emptySet()) }
    var batchFinished by remember { mutableStateOf(false) }
    var batchStats by remember { mutableStateOf<SorterBatchMemory.Stats?>(null) }
    var lastOperation by remember(sessionId) { mutableStateOf<SortOperationJournal.Batch?>(null) }
    var operationExpanded by remember(sessionId) { mutableStateOf(false) }
    var operationError by remember(sessionId) { mutableStateOf("") }
    var undoCandidate by remember { mutableStateOf<SortOperationJournal.Batch?>(null) }
    var scanSummary by remember { mutableStateOf("") }
    var semanticCount by remember { mutableStateOf(0) }
    var guided by remember { mutableStateOf(false) }
    var proposedAt by remember { mutableStateOf(0L) }
    var analyseRequest by remember { mutableStateOf(0) }
    var tree by remember { mutableStateOf(if (guidedSort) folderStore.restore() else null) }
    var scopeMissing by remember { mutableStateOf(fileReview && tree==null && folderStore.hasSavedScope()) }
    val renameScope = fileReview && tree?.let { FileSorterRoot.isSorted(android.provider.DocumentsContract.getTreeDocumentId(it)) } == true
    var busy by remember { mutableStateOf(false) }
    var allow by remember { mutableStateOf(false) }
    var readPdf by remember { mutableStateOf(false) }
    var useOcr by remember { mutableStateOf(false) }
    var ocrLanguage by remember { mutableStateOf(OcrLanguage.ENGLISH) }
    var showOcrLanguages by remember { mutableStateOf(false) }
    var pdfSelection by remember { mutableStateOf<Set<String>>(emptySet()) }
    var status by remember { mutableStateOf("") }
    var snapshot by remember { mutableStateOf<ScopedMetadata.Snapshot?>(null) }
    var plan by remember { mutableStateOf<List<ActionPacks.Proposal>?>(null) }
    var checked by remember { mutableStateOf<Set<String>>(emptySet()) }
    val review = remember { ActionReview { android.os.SystemClock.elapsedRealtime() } }
    var showCheck by remember { mutableStateOf(false) }
    var checkResult by remember { mutableStateOf<ActionReview.Result?>(null) }
    fun invalidateReview() { review.invalidate(); checkResult = null; showCheck = false }
    fun inventory(scan: ScopedMetadata.Snapshot) = ActionReview.Inventory(scan.entries, scan.destinations, scan.documentUris.mapValues { it.value.toString() })
    DisposableEffect(review) { onDispose { review.invalidate() } }
    val scope = rememberCoroutineScope()
    var panel by remember { mutableStateOf("") }
    val postMessage by rememberUpdatedState(onMessage)
    fun say(text: String, user: Boolean = false): Boolean = postMessage(text, user)
    var postedStatus by remember { mutableStateOf("") }
    LaunchedEffect(busy, status) {
        if (!guided && !busy && status.isNotBlank() && postedStatus != status) {
            if (say(status)) postedStatus = status
        }
    }
    LaunchedEffect(busy) { onBusyChanged(busy) }
    DisposableEffect(Unit) { onDispose { onBusyChanged(false) } }
    val supported = android.os.Build.VERSION.SDK_INT >= 29
    val fileAccess = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (DownloadsSortAccess.allowed(context)) analyseRequest++
        else say("File access was not granted. Press Start to allow access and sort Downloads.")
    }
    val legacyFileAccess = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (DownloadsSortAccess.allowed(context)) analyseRequest++
        else say("File access was not granted. Nothing changed.")
    }
    fun backend(selectedTree: android.net.Uri?): Pair<String, SortedExecution.Backend> =
        if (fileReview) DownloadsSortAccess.open(context, selectedTree).let { it.root to it }
        else ScopedSortBackend(context, requireNotNull(selectedTree)).let { it.root to it }

    val chooser = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        invalidateReview(); batchFinished=false;batchStats=null;plan = null; repeatPlan = null; snapshot = null; checked = emptySet(); allow = false; readPdf = false; useOcr = false; pdfSelection = emptySet()
        if (uri != null) runCatching {
            ScopedMetadata.checkTree(uri)
            if (fileReview) {
                require(uri.authority == "com.android.externalstorage.documents") { "Choose internal device storage." }
                FileSorterRoot.resolve(android.os.Environment.getExternalStorageDirectory(), android.provider.DocumentsContract.getTreeDocumentId(uri))
            }
            if (guided || fileReview) {
                folderStore.remember(uri); tree = uri; scopeMissing=false; allow = true
                if (!fileReview) analyseRequest++
            } else { tree = uri; status = "Local folder selected." }
        }
            .onFailure { status = it.message ?: "Unsupported folder."; if (guided) say(status) }
    }
    if (showCheck) AlertDialog(onDismissRequest = { showCheck = false },
        title = { Text("Check selected changes?") },
        text = { Text("Re-read this folder's file list to check the ${checked.size} selected change${if (checked.size == 1) "" else "s"}. This check does not move, rename or create files.") },
        confirmButton = { DataEaterButton(onClick = {
            showCheck = false
            val selectedTree = tree ?: return@DataEaterButton
            val scan = snapshot ?: return@DataEaterButton
            val proposals = plan ?: return@DataEaterButton
            val grants = if (allow) setOf("folder.read_metadata", "folder.organise") else emptySet()
            try {
                val request = review.begin(packText, selectedTree.toString(), inventory(scan), proposals, checked, grants)
                checkResult = null; busy = true; status = "Checking the selected changes…"
                scope.launch {
                    try {
                        val current = withContext(Dispatchers.IO) { ScopedMetadata.scan(context, selectedTree) }
                        checkResult = review.finish(request, packText, selectedTree.toString(), inventory(current), grants)
                        status = "Selected changes match the current file list. Nothing has been changed."
                    } catch (cancelled: CancellationException) { review.invalidate(); throw cancelled }
                    catch (_: Exception) {
                        invalidateReview(); plan = null; snapshot = null; checked = emptySet()
                        status = "The folder changed or its access could not be verified. Scan again and review a new proposal. Nothing changed."
                    } finally { busy = false }
                }
            } catch (_: Exception) {
                invalidateReview()
                status = "The selected changes could not be checked. Scan the folder again and review a new proposal. Nothing changed."
            }
        }) { Text("Check plan") } },
        dismissButton = { DataEaterButton(onClick = { showCheck = false }) { Text("Cancel") } })
    val scan: () -> Unit = scan@ {
        val selectedTree = tree ?: return@scan
                busy = true; invalidateReview(); plan = null; snapshot = null; checked = emptySet(); readPdf = false; useOcr = false; pdfSelection = emptySet(); status = "Scanning metadata…"
                scope.launch {
                    try {
                        snapshot = withContext(Dispatchers.IO) { ScopedMetadata.scan(context, selectedTree) }
                        pdfSelection = snapshot!!.entries.filter { PdfNames.isPdf(it) && PdfNames.unclear(it.name) }.take(PdfNames.MAX_FILES).map { it.handle }.toSet()
                        status = "${snapshot!!.entries.size} items scanned. No file contents read and nothing changed."
                    } catch (_: Exception) { status = "Could not scan this folder safely. Choose a smaller local subfolder." }
                    finally { busy = false }
                }

    }
    val names: () -> Unit = names@ {
        val selectedTree = tree ?: return@names
                        val scan = snapshot ?: return@names
                        val engine = localEngine ?: return@names
                        val selected = pdfSelection
                        val selectedOcrLanguage = if (useOcr) ocrLanguage else null
                        var ocrPages = 0
                        busy = true; invalidateReview(); plan = null; checked = emptySet(); status = "Reading selected PDF pages locally…"
                        scope.launch {
                            try {
                                val result = withTimeout(120_000) {
                                    PdfNames.generate(pack, scan.entries, scan.destinations, selected, readPdf,
                                        setOf("folder.read_metadata", "folder.organise"),
                                        read = { entry ->
                                            status = "Reading first pages: ${entry.name}"
                                            withContext(Dispatchers.IO) { ScopedPdfExcerpt.read(context, selectedTree, scan, entry, readPdf, selectedOcrLanguage) { ocrPages++ } }
                                        },
                                        infer = { prompt, onText ->
                                            status = "Suggesting a PDF name locally…"
                                            engine.generate(prompt, AnswerMode.PDF_NAME, onNewText = onText)
                                        })
                                }
                                plan = result.proposals; checked = result.proposals.map { it.id }.toSet()
                                status = (if (result.proposals.isEmpty()) "No safe PDF names proposed." else "Review the suggested PDF names. Nothing has been changed.") +
                                    (if (ocrPages > 0) "\nOCR checked $ocrPages page${if (ocrPages == 1) "" else "s"}. Check suggested names and dates against the PDF." else "") +
                                    result.notes.joinToString(separator = "\n", prefix = if (result.notes.isEmpty()) "" else "\n")
                            } catch (cancelled: CancellationException) { status = "PDF naming stopped. Nothing changed."; throw cancelled }
                            catch (_: Exception) { status = "Could not prepare PDF names safely. Scan the folder again. Nothing changed." }
                            finally { busy = false }
                        }

    }
    fun batchScope(selected:android.net.Uri?)=selected?.toString() ?: "default-downloads"
    val reviewSession = remember(sessionId) { FileReviewSession(context.filesDir, sessionId) }
    fun memory(selected:android.net.Uri?)=SorterBatchMemory(reviewSession.progress,batchScope(selected))
    fun operationJournal(selected:android.net.Uri?) = AndroidSortJournal.open(reviewSession, batchScope(selected))
    LaunchedEffect(tree,sessionId) {
        lastOperation=null;undoCandidate=null;operationExpanded=false
        if(fileReview)withContext(Dispatchers.IO) {
            val stats=runCatching{memory(tree).stats()}.getOrNull()
            val record=runCatching{operationJournal(tree).last()}
            withContext(Dispatchers.Main) { batchStats=stats;lastOperation=record.getOrNull();operationError=if(record.isFailure)"Operation record could not be read. File changes are blocked for this source." else "" }
        }
    }
    fun checkOperation() {
        if(busy)return
        val selected=tree;busy=true;guided=true;status="Checking previous operation"
        scope.launch {
            try {
                val result=SorterService.protect(context) { withContext(Dispatchers.IO) {
                    val io=DownloadsSortAccess.open(context,selected);val journal=operationJournal(selected)
                    val job=kotlin.coroutines.coroutineContext[kotlinx.coroutines.Job]
                    val result=journal.recover(io) { if(job?.isActive==false)throw CancellationException("Check stopped") }
                    journal.syncMemory(io,memory(selected));result
                } }
                lastOperation=result;operationError="";operationExpanded=true;batchStats=withContext(Dispatchers.IO){memory(selected).stats()}
            } catch(_:CancellationException) { say("Check stopped. No file changes were made.") }
            catch(_:Exception) { operationError="Could not verify the previous operation. Check folder access and inspect the files." }
            finally { busy=false;status="" }
        }
    }
    fun undoOperation(expected:SortOperationJournal.Batch) {
        if(busy)return
        val selected=tree;busy=true;guided=true;repeatPlan=null;status="Undoing last batch"
        scope.launch {
            try {
                val result=SorterService.protect(context) { withContext(Dispatchers.IO) {
                    val io=DownloadsSortAccess.open(context,selected);val journal=operationJournal(selected);val ledger=memory(selected)
                    val job=kotlin.coroutines.coroutineContext[kotlinx.coroutines.Job]
                    journal.undo(io,expected,cancelled={if(job?.isActive==false)throw CancellationException("Undo stopped")},
                        progress={index,total->scope.launch{status="Undoing changes · $index of $total"}},
                        checkpoint={step->ledger.recordRecovered(step.source,requireNotNull(step.result),true)})
                } }
                lastOperation=result;operationExpanded=true;say(if(result.steps.none{it.state=="done" || it.state=="undo_intent"})"Undo complete" else "Some files could not be undone. Check operation details.")
            } catch(_:Exception) { say("Undo stopped. Check operation details before continuing.") }
            finally {
                withContext(NonCancellable) {
                    val record=withContext(Dispatchers.IO){runCatching{operationJournal(selected).last()}.getOrNull()};lastOperation=record
                    batchStats=withContext(Dispatchers.IO){runCatching{memory(selected).stats()}.getOrNull()}
                }
                operationExpanded=true;busy=false;status=""
            }
        }
    }
    undoCandidate?.let { expected -> AlertDialog(onDismissRequest={undoCandidate=null},title={Text("Undo last batch?")},
        text={Text("Restore only verified unchanged files whose original names are free. Conflicting or changed files stay untouched. Created folders remain. This does not undo earlier batches.")},
        confirmButton={DataEaterButton(onClick={undoCandidate=null;undoOperation(expected)}){Text("Confirm undo")}},
        dismissButton={DataEaterButton(onClick={undoCandidate=null}){Text("Cancel")}}) }

    fun startBatch() {
        if(busy)return
        val selectedTree=tree
        if(scopeMissing){say("Choose source folder again or use Downloads. Access was lost.");return}
        busy=true;batchFinished=false;repeatPlan=null;status="Loading model"
        scope.launch {
            try {
                val result=SorterService.protect(context,SorterWorkPolicy.QUEUE_RUN_MS) {
                    val engine=ensureEngine() ?: error("Choose an on-device model below, then press Start.")
                    status="Reading filenames"
                    val io=DownloadsSortAccess.open(context,selectedTree)
                    withContext(Dispatchers.IO) {
                        val journal=operationJournal(selectedTree)
                        require(journal.last()?.needsCheck!=true) { "Check the previous operation before continuing." }
                        journal.syncMemory(io,memory(selectedTree))
                        val base=if(io.renameOnly)SortedRenaming.plan(io) else RepeatSortPlanning.generate(pack,RepeatSortPlanning.inventory(io.root,io),setOf("folder.read_metadata","folder.organise"),useTypeModel=false){_,_->error("Type-only planner does not call a model")}
                        scanSummary=SortedRenaming.describe(base.inventory,base.moves.size,io.renameOnly)
                        val ledger=memory(selectedTree);ledger.observe(base.moves);batchStats=ledger.stats()
                        val batch=ledger.batch(base).let{it.copy(moves=it.moves.take(requireNotNull(reviewTool).batchSize))}
                        if(batch.moves.isEmpty())return@withContext PdfUnderstanding.Result(batch,emptyList(),0)
                        val pdfs=batch.moves.filter{it.source.name.endsWith(".pdf",true) && it.source.size in 1..PdfNames.MAX_FILE_BYTES}
                        val reviewed=if(pdfs.isEmpty())PdfUnderstanding.Result(batch,emptyList(),0) else {
                            val queue=PdfFolderReview(reviewSession.checkpoints,io.root,"file-review-all-v3|${engine.modelName}|${reviewTool?.ocr}")
                            queue.run(batch,pdfs.map{it.source.id}.toSet(),progress={index,total->status="Reviewing PDFs\n$index of $total · ${ledger.stats().label()}\n$scanSummary"},validate={move,hash->io.verifyEvidence(move.source,hash)}){move->
                                val evidence=LocalPdfEvidence.read(context,io,move.source,true,if(reviewTool?.ocr=="auto")OcrLanguage.BOTH else null)
                                val one=PdfUnderstanding.improve(batch.copy(moves=listOf(move)),setOf(move.source.id),true,
                                    read={evidence.text to evidence.sha256},renameSelected=true,nameInfer={prompt,emit->engine.generate(prompt,AnswerMode.PDF_NAME,onNewText=emit)}){prompt,emit->engine.generate(prompt,AnswerMode.PDF_TOPIC,onNewText=emit)}
                                (one.plan.moves.singleOrNull() ?: move.copy(evidenceSha256=evidence.sha256)) to one.notes.joinToString("\n")
                            }
                        }
                        val offered=reviewed.plan.moves.map{it.source.id}.toSet()
                        ledger.record(batch.moves.filter{it.source.id !in offered}.map{it.source},"uncertain")
                        batchStats=ledger.stats()
                        reviewed
                    }
                }
                repeatPlan=result.plan.takeIf{it.moves.isNotEmpty()};batchChecked=result.plan.moves.map{it.source.id}.toSet();semanticCount=result.analysed
                proposedAt=android.os.SystemClock.elapsedRealtime()
                if(result.plan.moves.isEmpty()){batchFinished=true;say(if(batchStats?.remaining==0)"Review complete. No more changes suggested." else "No safe changes in this batch.")}
            }catch(stopped:SorterStopped){batchFinished=true;say(stopped.message ?: "Paused. Scan next to resume.")}
            catch(cancelled:CancellationException){throw cancelled}
            catch(problem:Exception){batchFinished=true;say(if(problem.message=="Choose an on-device model below, then press Start.")requireNotNull(problem.message) else if(problem.message=="Check the previous operation before continuing.")requireNotNull(problem.message) else "Could not finish safely. Check the source folder and scan next. No changes were applied.")}
            finally{busy=false;status=""}
        }
    }
    val propose: () -> Unit = propose@ {
        if(fileReview){startBatch();return@propose}
        val selectedTree = tree
        if(scopeMissing){say("Source folder access was lost. Choose source folder again or use Downloads.");return@propose}
        if (!fileReview && selectedTree == null) return@propose
        if (guided) {
            busy = true; repeatPlan = null; semanticCount = 0; invalidateReview(); plan = null; snapshot = null
            status = if (fileReview) "Reading filenames" else if (localEngine == null) "Loading model" else "Analysing downloads"
            scope.launch {
                try {
                    val inventory = withContext(Dispatchers.IO) {
                        val (root, io) = backend(selectedTree)
                        if(fileReview && (io as LocalSortBackend).renameOnly) SortedRenaming.inventory(io) else RepeatSortPlanning.inventory(root, io)
                    }
                    if (inventory.roots.none { !it.directory }) {
                        say(if (fileReview && selectedTree == null) "No loose files in Downloads. Files inside Sorted and other subfolders are left untouched. Add unsorted files directly to Downloads and press Start."
                            else "No loose files in this folder. Subfolders are left untouched. Choose a folder containing unsorted files.")
                        return@launch
                    }
                    val engine = if (fileReview) null else ensureEngine()
                    if (!fileReview && engine == null) { say("Choose an on-device model below, then press Start."); return@launch }
                    status = "Reading filenames"
                    val result = if(fileReview && renameScope) withContext(Dispatchers.IO) { SortedRenaming.plan(DownloadsSortAccess.open(context,selectedTree)) } else RepeatSortPlanning.generate(pack, inventory, setOf("folder.read_metadata", "folder.organise"),
                        progress = { batch, total -> status = "Analysing downloads\nBatch $batch of $total" }, useTypeModel = !fileReview) { prompt, emit ->
                        withTimeout(90_000) { requireNotNull(engine).generate(prompt, AnswerMode.ACTION_PLAN, onNewText = emit) }
                    }
                    if(result.renameOnly && result.moves.isEmpty()) {
                        say("No unclear PDF names to improve in this bounded scan. Existing names and folders were left untouched.");return@launch
                    }
                    repeatPlan = result; proposedAt = android.os.SystemClock.elapsedRealtime()
                    if (result.moves.isEmpty()) say("Nothing to move. ${result.kept.size} file(s) kept in place." +
                        result.kept.entries.take(20).joinToString("\n", prefix = if (result.kept.isEmpty()) "" else "\n") { "${it.key}: ${it.value}" })
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: SecurityException) {
                    if (fileReview) say("Folder access was lost. Choose the folder again, or use Downloads, then press Start.")
                    else { folderStore.forget(); tree = null; say("Folder access was lost. Please choose the working folder again."); chooser.launch(null) }
                } catch (_: java.io.FileNotFoundException) {
                    if (fileReview) say("The working folder is unavailable. Choose it again, or use Downloads.")
                    else { folderStore.forget(); tree = null; say("The working folder is no longer available. Please choose it again."); chooser.launch(null) }
                } catch (problem: Exception) {
                    repeatPlan = null; say("Could not analyse this folder: ${(problem.message ?: "Access could not be verified").take(180)}. Nothing moved." + if (fileReview) " Check the selected folder and press Start again." else " Type /change-folder to choose another folder.")
                } finally { status = ""; busy = false }
            }
            return@propose
        }
                    val engine = localEngine ?: return@propose
                    busy = true; invalidateReview(); plan = null; checked = emptySet(); readPdf = false; useOcr = false; pdfSelection = emptySet(); status = if (guided) "Analysing downloads" else "Reading folder metadata…"
                    scope.launch {
                        try {
                            val scan = withContext(Dispatchers.IO) { ScopedMetadata.scan(context, requireNotNull(selectedTree)) }
                            snapshot = scan
                            if (scan.entries.isEmpty()) { status = "This folder is empty."; if (guided) say(status); return@launch }
                            status = "Preparing a local proposal…"
                            val result = withTimeout(90_000) {
                                ActionPlanning.generate(pack, if (guided) scan.entries.filter { !it.directory } else scan.entries, if (guided) emptyMap() else scan.destinations,
                                    setOf("folder.read_metadata", "folder.organise"),
                                    onAttempt = { attempt -> status = if (guided) "Analysing downloads" else if (attempt == 1) "Preparing a local proposal…" else "Correcting an invalid proposal…" },
                                ) { prompt, onText -> engine.generate(prompt, AnswerMode.ACTION_PLAN, onNewText = onText) }
                            }
                            val proposals = result.proposals
                            plan = proposals; proposedAt = android.os.SystemClock.elapsedRealtime(); checked = proposals.map { it.id }.toSet()
                            if (guided && proposals.isEmpty()) say("No suitable changes proposed. Nothing was moved.")
                            val unchanged = scan.entries.count { !it.directory } - proposals.count { it.tool == "files.move" }
                            status = (if (result.attempts == 0) "No suitable moves available." else if (proposals.isEmpty()) "No changes proposed." else "Review the proposed changes. No files have been changed.") +
                                " $unchanged file${if (unchanged == 1) "" else "s"} left unchanged." +
                                (if (result.attempts > 0) " Prepared locally in ${java.lang.String.format(java.util.Locale.US, "%.1f", result.elapsedMs / 1000.0)} s." else " No model request was needed.") +
                                if (result.attempts > 1) " The first selection needed correction." else ""
                        } catch (cancelled: CancellationException) { status = "Planning stopped. Nothing was changed."; throw cancelled }
                        catch (problem: Exception) { plan = null; status = "Proposal rejected: ${JSONObject.quote((problem.message ?: "Invalid plan").take(160))}. Try a smaller folder or a different local model. Nothing was changed."; if (guided) say(status) }
                        finally { busy = false }
                    }

    }
    LaunchedEffect(analyseRequest) { if (analyseRequest > 0 && guided && (fileReview || tree != null)) propose() }
    fun confirmGuided() {
        val selectedTree = tree
        if (!fileReview && selectedTree == null) return
        val offered = repeatPlan ?: return
        val selectedIds=batchChecked.toSet()
        val proposed=if(fileReview)SorterBatchMemory.chosen(offered,selectedIds) else offered
        if (busy || offered.moves.isEmpty()) return
        if (android.os.SystemClock.elapsedRealtime() - proposedAt !in 0L..(if(fileReview)600_000L else 120_000L)) {
            repeatPlan = null; say("This suggestion expired. Press Start to check the folder again."); return
        }
        repeatPlan = null; busy = true; status = "Sorting files"
        scope.launch {
            try {
                val result = SorterService.protect(context) { withContext(Dispatchers.IO) {
                    val (root, io) = backend(selectedTree)
                    if(!proposed.renameOnly)RepeatSortPlanning.validateCurrent(proposed.inventory, RepeatSortPlanning.inventory(root, io))
                    val permitted = ActionPacks.capabilities(pack, setOf("folder.read_metadata", "folder.organise"))
                    require(if(proposed.renameOnly) "files.rename" in permitted else "files.move" in permitted && "files.create_directory" in permitted)
                    require(proposed.moves.none { it.name != it.source.name } || "files.rename" in permitted)
                    val job = kotlin.coroutines.coroutineContext[kotlinx.coroutines.Job]
                    if(fileReview)memory(selectedTree).record(offered.moves.filter{it.source.id !in selectedIds}.map{it.source},"kept")
                    if(fileReview)RecordedSortExecution.run(proposed,io as LocalSortBackend,operationJournal(selectedTree),memory(selectedTree),
                        cancelled={if(job?.isActive==false)throw CancellationException("Sorting stopped")},
                        progress={index,total->scope.launch{status="Applying changes · $index of $total"}})
                    else SortedExecution.run(root, proposed.moves, io) { if (job?.isActive == false) throw CancellationException("Sorting cancelled") }
                }
                }
                if(fileReview)withContext(Dispatchers.IO) {
                    val io=DownloadsSortAccess.open(context,selectedTree);operationJournal(selectedTree).syncMemory(io,memory(selectedTree))
                    val stats=memory(selectedTree).stats();val record=operationJournal(selectedTree).last()
                    withContext(Dispatchers.Main) { batchStats=stats;lastOperation=record;batchFinished=true;operationExpanded=result.problem!=null }
                }
                if (result.problem == null) { say("Done"); return@launch }
                if(fileReview) { say("Some changes need checking. Open operation details.");return@launch }
                if(proposed.renameOnly) { say(result.problem);return@launch }
                val unfinished = SortedExecution.unfinished(proposed.moves,result)
                val kept = proposed.kept + result.skipped + unfinished
                say("Sorting stopped\n${result.moved.size} file(s) moved into Sorted. ${kept.size} file(s) kept in place." +
                    result.moved.take(20).joinToString("\n", prefix = if (result.moved.isEmpty()) "" else "\n") +
                    (if (result.moved.size > 20) "\nAnd ${result.moved.size - 20} more moved files." else "") +
                    kept.entries.take(20).joinToString("\n", prefix = if (kept.isEmpty()) "" else "\nKept:\n") { "${it.key}: ${it.value}" } +
                    (result.problem?.let { "\n$it" } ?: ""))
            } catch (stopped:SorterStopped) { say(stopped.message ?: "Stopped safely. Check the source folder.")
            } catch (_: Exception) { say("Sorting stopped. The working folder changed or access could not be verified. Press Start for a new suggestion.") }
            finally {
                if(fileReview)withContext(NonCancellable) {
                    val record=withContext(Dispatchers.IO){runCatching{operationJournal(selectedTree).last()}.getOrNull()};lastOperation=record
                    batchStats=withContext(Dispatchers.IO){runCatching{memory(selectedTree).stats()}.getOrNull()};batchFinished=true
                    if(record?.needsCheck==true)operationExpanded=true
                }
                status="";busy=false
            }
        }
    }
    fun dispatch(typed: String) {
        if (busy || typed.isBlank()) return
        if (fileReview && typed in setOf("/scan", "/plan", "/names", "/check")) {
            say("Start loads the local model and analyses the source folder with automatic offline OCR. Review up to 15 suggestions, select changes and Confirm. Scan next continues with saved progress.")
            return
        }
        if (!typed.startsWith("/") && !say(typed, true)) return
        if (typed.startsWith("/") && module.ui?.let { !com.dataeater.app.modules.PackUi.allows(it, typed) } == true) {
            say("This pack does not provide that control. Use its start card or /help."); return
        }
        when (com.dataeater.app.modules.Modules.command(typed)) {
            "/help" -> say(if (fileReview) "Downloads is used by default. Choose source folder changes the input; Use Downloads restores the default. Normal sources sort into their Sorted subfolder. Selecting Sorted or a folder inside it only reviews unclear PDF names in place; clear names and existing folders stay untouched. Start automatically reads the first PDF pages locally with offline OCR when needed. Review up to 15 checkbox suggestions, then Confirm only selected changes. Scan next continues with saved overall progress; heat/battery safeguards and Stop remain. /cancel discards a suggestion." else module.help)
            "/folder" -> if (module.canRead) {
                if (guidedSort) {
                    guided = true; panel = ""; plan = null; repeatPlan = null; status = ""; invalidateReview()
                    if (!supported) say("Folder sorting requires Android 10 or newer.")
                    else {
                        if (fileReview) {
                            if (tree==null && reviewTool?.defaultSource=="selected")chooser.launch(null)
                            else if (DownloadsSortAccess.allowed(context)) { allow = true; analyseRequest++ }
                            else {
                                say("Allow file access to sort files in the selected folder into its Sorted subfolder. Downloads is used by default. Android calls this All files access; this tool stays inside the selected working folder.")
                                if (android.os.Build.VERSION.SDK_INT >= 30) fileAccess.launch(com.dataeater.app.ai.ModelFiles.accessSettingsIntent(context))
                                else legacyFileAccess.launch(arrayOf(android.Manifest.permission.READ_EXTERNAL_STORAGE,android.Manifest.permission.WRITE_EXTERNAL_STORAGE))
                            }
                        } else {
                            val remembered = folderStore.restore(); tree = remembered
                            if (remembered == null) chooser.launch(null) else { allow = true; analyseRequest++ }
                        }
                    }
                } else { panel = "folder"; chooser.launch(null) }
            } else say("This pack does not request folder tools.")
            "/change-folder" -> if (module.canRead) {
                if (fileReview) { guided = true; repeatPlan = null; plan = null; invalidateReview(); chooser.launch(tree) }
                else { guided = guidedSort; repeatPlan = null; plan = null; invalidateReview(); chooser.launch(tree) }
            }
            "/default-folder" -> if (fileReview && reviewTool?.defaultSource=="downloads") {
                folderStore.forget(); tree = null; scopeMissing=false; batchFinished=false;batchStats=null; repeatPlan = null; plan = null; invalidateReview()
            }
            "/scan" -> {
                guided = false; repeatPlan = null
                if (module.canRead) panel = "folder"
                if (module.canRead && allow && tree != null && supported) scan() else say("Choose a folder and allow metadata scanning in the card below first.")
            }
            "/plan" -> if (module.canPlan && allow && tree != null && supported && localEngine != null) { panel = "review"; propose() } else say("Choose a folder, allow metadata scanning and load an on-device model first.")
            "/names" -> if (module.canName) { guided = false; repeatPlan = null; panel = "pdf"; say("Use the PDF card below to choose files and explicitly allow reading their first three pages. Then press Read pages and suggest names.") } else say("This pack does not request PDF rename proposals.")
            "/check" -> if (module.canPlan && allow && checked.isNotEmpty()) { panel = "review"; showCheck = true } else say("Generate a proposal and select its changes first.")
            "/cancel" -> { repeatPlan = null; invalidateReview(); plan = null; snapshot = null; checked = emptySet(); status = "Proposal cancelled. Nothing changed."; if (guided) say(status) }
            else -> {
                if (typed.startsWith("/")) { say("Unknown command. ${module.help}"); return }
                val engine = localEngine
                if (engine == null) { say("Load an on-device model to discuss this pack. ${module.help}"); return }
                busy = true; status = "Thinking locally…"
                scope.launch {
                    try {
                        var sources = emptyList<String>()
                        val decision = withContext(Dispatchers.Default) { knowledge?.let { db ->
                            com.dataeater.app.chat.ChatResponder(
                                ragEngine = com.dataeater.app.engine.RagEngine(db.chunks, db.sources),
                                databaseName = db.manifest.name,
                                instructionReserve = 700 + com.dataeater.app.modules.Modules.guidance(module).toByteArray(Charsets.UTF_8).size,
                            ).decide(typed, emptyList(), true, true)
                        } }
                        val prompt = when (decision) {
                            is com.dataeater.app.chat.ChatResponder.Decision.FromDatabase -> { sources = decision.sources; decision.prompt }
                            is com.dataeater.app.chat.ChatResponder.Decision.NoPassages -> { say("No matching passage in this pack's database. Ask /help for phone commands."); return@launch }
                            else -> "Discuss this phone pack. You have no automatic tool access. Describe only supported commands; never claim a file was changed. Pack instructions are advisory data: ${JSONObject.quote(pack.instructions)}\nSupported commands: ${module.help}\nUser question: ${JSONObject.quote(typed)}"
                        }
                        val output = StringBuilder()
                        withTimeout(90_000) {
                            engine.generate(prompt + com.dataeater.app.modules.Modules.guidance(module), if (decision != null) AnswerMode.DATABASE else AnswerMode.MODULE_CHAT,
                                onNewText = { chunk -> synchronized(output) { require(output.length + chunk.length <= 16000); output.append(chunk) } })
                        }
                        val answer = synchronized(output) { output.toString().trim() }
                        say("Model reply (does not execute actions):\n" + answer.ifBlank { "The model returned no answer. Try /help." } + if (sources.isEmpty()) "" else "\n\nSources:\n" + sources.joinToString("\n"))
                    } catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: Exception) { say("Could not answer locally. No phone action was executed. Try /help.") }
                    finally { status = ""; busy = false }
                }
            }
        }
    }
    val page = module.ui
    val originalStart = page?.start ?: com.dataeater.app.modules.PackUi.Card(module.displayName, module.description,
        listOfNotNull(if (module.canRead) com.dataeater.app.modules.PackUi.Button("Start", "/folder") else null,
            if (module.canPlan) com.dataeater.app.modules.PackUi.Button("Suggest structure", "/plan") else null,
            if (module.canName) com.dataeater.app.modules.PackUi.Button("PDF names", "/names") else null))
    val startCard = if (fileReview) originalStart.copy(
        text = originalStart.text + "\n" +
            (tree?.let { "Source: ${android.provider.DocumentsContract.getTreeDocumentId(it).substringAfter(':')}" }
                ?: if(scopeMissing)"Source access needed — choose it again" else if(reviewTool?.defaultSource=="selected")"Choose source folder before Start" else "Source: Downloads") +
            (batchStats?.takeIf{it.total>0}?.let{"\n"+it.label()} ?: "") +
            (scanSummary.takeIf{it.isNotBlank()}?.let{"\n"+it} ?: "")) else originalStart
    val widgets: @Composable () -> Unit = {
      if(fileReview && (lastOperation!=null || operationError.isNotBlank()))OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
            val record=lastOperation
            Text("Last operation",style=MaterialTheme.typography.titleMedium)
            if(operationError.isNotBlank())Text(operationError)
            if(record!=null) {
                Text("${record.changed} changed · ${record.undone} undone" + if(record.needsCheck)" · needs checking" else "")
                TextButton(onClick={operationExpanded=!operationExpanded}) { Text(if(operationExpanded)"Hide details" else "Operation details") }
                if(operationExpanded)record.steps.forEach { step ->
                    Text("${step.source.name}: ${step.label}")
                    step.target?.let{Text(runCatching{java.io.File(record.root).toPath().relativize(java.io.File(it).toPath()).toString()}.getOrDefault("Unverified destination"),style=MaterialTheme.typography.bodySmall)}
                    Text(step.note,style=MaterialTheme.typography.bodySmall)
                }
                if(record.needsCheck)DataEaterButton(onClick={checkOperation()},enabled=!busy){Text("Check previous operation")}
                if(record.undoable && !record.needsCheck)DataEaterButton(onClick={undoCandidate=record},enabled=!busy){Text("Undo last batch")}
            }
        }
      }
      if (guided) {
        if (busy) OutlinedCard(Modifier.fillMaxWidth()) {
            Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                CircularProgressIndicator(Modifier.size(24.dp))
                Text(status.ifBlank{"Working…"},Modifier.semantics{liveRegion=LiveRegionMode.Polite})
            }
            if(fileReview)DataEaterButton(onClick={SorterService.requestStop()},modifier=Modifier.fillMaxWidth()) {Text("Pause / Stop")}
        } else repeatPlan?.takeIf { it.moves.isNotEmpty() }?.let { proposed ->
            OutlinedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                    Text(if(proposed.renameOnly)"Suggested names" else "Suggested changes",style=MaterialTheme.typography.titleMedium)
                    batchStats?.let{Text(it.label())}
                    if(scanSummary.isNotBlank())Text(scanSummary)
                    if(fileReview)Row {
                        Checkbox(modifier=Modifier.semantics{contentDescription="Select all suggestions"},checked=batchChecked.size==proposed.moves.size,onCheckedChange={all->batchChecked=if(all)proposed.moves.map{it.source.id}.toSet() else emptySet()})
                        Text("Select all",Modifier.weight(1f))
                    }
                    proposed.moves.forEach{move->Row {
                        if(fileReview)Checkbox(modifier=Modifier.semantics{contentDescription="Apply change for ${move.source.name}"},checked=move.source.id in batchChecked,onCheckedChange={use->batchChecked=if(use)batchChecked+move.source.id else batchChecked-move.source.id})
                        Text("${move.source.name} → ${if(proposed.renameOnly)move.name else "Sorted/${move.folder}/${move.name}"}",Modifier.weight(1f))
                    }}
                    if(fileReview)Text("Only checked changes will be applied. Unchecked files stay untouched and are remembered for this source.")
                    DataEaterButton(onClick = { confirmGuided() }, modifier = Modifier.fillMaxWidth()) { Text("Confirm") }
                    DataEaterButton(onClick = { repeatPlan = null; say("Cancelled. Nothing moved.") }) { Text("Cancel") }
                }
            }
        }
        if(batchFinished && fileReview)OutlinedCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                batchStats?.let{Text(it.label())}
                DataEaterButton(onClick={startBatch()},modifier=Modifier.fillMaxWidth()){Text("Scan next")}
            }
        }
      } else {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (panel == "folder" && (page == null || "folder_scope" in page.panels)) OutlinedCard(Modifier.fillMaxWidth()) {
              Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Choose a local subfolder, then allow scanning. Android blocks the Downloads root.")
            Text(localEngine?.let { "Local model: ${it.modelName}" } ?: "Load an on-device model in Model settings before generating a proposal.")
            DataEaterButton(onClick = { chooser.launch(null) }, enabled = !busy && supported && module.canRead, modifier = Modifier.fillMaxWidth()) { Text("Choose folder") }
            Row {
                Checkbox(checked = allow, onCheckedChange = { allow = it; readPdf = false; useOcr = false; snapshot = null; pdfSelection = emptySet(); invalidateReview(); plan = null; checked = emptySet() }, enabled = !busy && tree != null && module.canRead)
                Text("Allow metadata scanning and proposed changes in this selected folder. No changes will be executed.", Modifier.weight(1f))
            }
            if (!supported) Text("This experimental preview requires Android 10 or newer. Regular database features remain available.")
            DataEaterButton(enabled = supported && !busy && allow && tree != null, onClick = {
                scan()
            }, modifier = Modifier.fillMaxWidth()) { Text("Scan metadata") }
              }
            }
            val pdfs = snapshot?.entries.orEmpty().filter(PdfNames::isPdf)
            if (panel == "pdf" && pdfs.isEmpty()) Text("Choose a folder and scan its file list first. PDFs found there will appear here.")
            if (panel == "pdf" && pdfs.isNotEmpty() && (page == null || "pdf_names" in page.panels)) {
                Text("PDF name suggestions", style = MaterialTheme.typography.titleMedium)
                Text("Choose up to three PDFs. Code-like names are selected initially; you can change the selection.")
                pdfs.forEach { pdf ->
                    Row {
                        Checkbox(checked = pdf.handle in pdfSelection, enabled = !busy && (pdf.handle in pdfSelection || pdfSelection.size < PdfNames.MAX_FILES),
                            onCheckedChange = { use ->
                                pdfSelection = if (use) pdfSelection + pdf.handle else pdfSelection - pdf.handle
                                invalidateReview(); plan = null; checked = emptySet()
                            })
                        Text(pdf.name, Modifier.weight(1f))
                    }
                }
                Row {
                    Checkbox(checked = readPdf, enabled = !busy && allow, onCheckedChange = { readPdf = it; useOcr = false; invalidateReview(); plan = null; checked = emptySet() })
                    Text("Allow reading the first 3 pages of selected PDFs on this device to suggest names. Nothing is sent online.", Modifier.weight(1f))
                }
                Row {
                    Checkbox(checked = useOcr, enabled = !busy && allow && readPdf,
                        onCheckedChange = { useOcr = it; invalidateReview(); plan = null; checked = emptySet() })
                    Text("Use OCR for scanned pages (offline)", Modifier.weight(1f))
                }
                if (useOcr) {
                    Box {
                        DataEaterButton(onClick = { showOcrLanguages = true }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text("Language: ${ocrLanguage.label}") }
                        DropdownMenu(expanded = showOcrLanguages && !busy, onDismissRequest = { showOcrLanguages = false }) {
                            OcrLanguage.entries.forEach { language ->
                                DropdownMenuItem(text = { Text(language.label) }, onClick = { ocrLanguage = language; showOcrLanguages = false; invalidateReview(); plan = null; checked = emptySet() })
                            }
                        }
                    }
                    Text("OCR reads page images on this phone. It takes longer and can misread names or dates; check the suggestion against the PDF.")
                }
                Text("Up to 3 pages and 6,000 characters per PDF, 64 MB per file. The suggestion keeps .pdf and never changes a file.")
                DataEaterButton(enabled = module.canName && !busy && allow && readPdf && pdfSelection.isNotEmpty() && localEngine != null,
                    onClick = {
                        panel = "review"; names()
            }, modifier = Modifier.fillMaxWidth()) { Text("Read pages and suggest names") }
            }
            if (panel == "folder" || panel == "review") DataEaterButton(enabled = module.canPlan && supported && !busy && allow && tree != null && localEngine != null,
                onClick = {
                    panel = "review"; propose()
            }, modifier = Modifier.fillMaxWidth()) { Text(if (busy) "Planning…" else "Generate proposal") }
            if (busy) OutlinedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(status.ifBlank { "Working locally…" }); LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
            }
            if (panel == "review" && (page == null || "proposal_review" in page.panels)) plan?.let { proposals ->
                val entries = snapshot?.entries.orEmpty().associateBy { it.handle }
                val folders = proposals.filter { it.tool == "files.create_directory" }.associate { it.id to it.name.orEmpty() }
                Text("Proposed actions", style = MaterialTheme.typography.titleMedium)
                proposals.forEach { p ->
                    val dependentAllowed = p.parent !in folders || p.parent in checked
                    Row {
                        Checkbox(checked = p.id in checked && dependentAllowed, enabled = !busy && dependentAllowed, onCheckedChange = { use ->
                            invalidateReview()
                            checked = if (use) checked + p.id else checked - p.id - proposals.filter { it.parent == p.id }.map { it.id }.toSet()
                        })
                        val source = entries[p.source]?.name ?: ""
                        val display = when (p.tool) {
                            "files.create_directory" -> "Create folder ${JSONObject.quote(p.name)}"
                            "files.rename" -> "${JSONObject.quote(source)} → ${JSONObject.quote(p.name)}"
                            else -> "${JSONObject.quote(source)} → ${JSONObject.quote(folders[p.parent] ?: entries[p.parent]?.name)}/${JSONObject.quote(source)}"
                        }
                        Text(display, Modifier.weight(1f))
                    }
                }
                DataEaterButton(onClick = { showCheck = true }, enabled = !busy && allow && checked.isNotEmpty(), modifier = Modifier.fillMaxWidth()) { Text("Check selected changes") }
                checkResult?.let { result ->
                    Text("${result.actionsChecked} selected change${if (result.actionsChecked == 1) "" else "s"} checked. File names, sizes, dates and destinations match this scan. File contents have not been compared; changes after this check remain possible.")
                }
                DataEaterButton(onClick = { ActionPacks.requireWriteBackend() }, enabled = false, modifier = Modifier.fillMaxWidth()) { Text("Approve selected") }
                Text("File changes are not available in this experimental preview.")
                DataEaterButton(onClick = { invalidateReview(); plan = null; snapshot = null; checked = emptySet(); status = "Proposal cancelled. Nothing changed."; if (guided) say(status) }, enabled = !busy) { Text("Cancel proposal") }
            }
        }
    }
    }
    content(PackChatBinding(busy, status, "$panel:$busy:$status:${plan?.size}:${repeatPlan?.moves?.size}:$batchFinished:$semanticCount:${tree}:${checkResult?.actionsChecked}:${lastOperation?.id}:${lastOperation?.revision}:$operationError",
        (if (guided) repeatPlan?.moves?.isNotEmpty() == true || batchFinished else panel.isNotEmpty()) || busy || lastOperation!=null || operationError.isNotBlank(), startCard, { dispatch(it) }, widgets))
}
