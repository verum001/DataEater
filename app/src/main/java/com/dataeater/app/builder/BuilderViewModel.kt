package com.dataeater.app.builder

import com.dataeater.app.ai.Gguf
import com.dataeater.app.ai.LocalEngineFactory
import com.dataeater.app.ai.ModelFiles

import android.app.Application
import android.net.Uri
import com.dataeater.app.ocr.OcrLanguage
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import com.dataeater.app.data.DatabaseFiles
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

class BuilderViewModel internal constructor(application: Application, private val outputFolder: () -> File) : AndroidViewModel(application) {
    constructor(application: Application) : this(application, DatabaseFiles::folder)

    enum class Task(val title: String, val description: String, val action: String) {
        BUILD("Build database", "Choose documents and save one database for your questions.", "Build database"),
        REVIEW("Prepare text review", "Extract editable text and an LLM prompt. Nothing is sent online.", "Prepare review"),
        REVIEWED("Build reviewed text", "Build checked edits while keeping original page references.", "Build database"),
        INSPECT("Check database", "Check fingerprints and see extraction quality.", "Check database"),
        ENCRYPT("Protect database", "Create a locked copy and keep its content key private.", "Protect database"),
        KEY("Create signing key", "Create a private key and its matching public key.", "Create signing key"),
        LICENCE("Issue access code", "Create an unlock code for the phone that sent its request code.", "Issue access code")
    }
    enum class ReturnKind { TEXT, ILLUSTRATED }
    data class Review(val id: String, val name: String, val kind: ReturnKind? = null, val pending: String? = null)
    data class Result(val text: String, val file: File? = null, val review: Review? = null,
        val signing: PublisherVault.Item? = null, val secret: PublisherVault.Item? = null, val quality: File? = null,
        val pages: PageSummary? = null, val originalInputs: List<BuilderFiles.Input> = emptyList(),
        val checkReport: File? = null, val batchReport: File? = null,
        val batchNotes: Map<PageSummary.Row, String> = emptyMap(), val batchLabel: String = "", val parts: List<File> = emptyList())
    data class State(val task: Task = Task.BUILD, val inputs: List<BuilderFiles.Input> = emptyList(), val database: BuilderFiles.Input? = null,
        val fields: Map<String, String> = mapOf("name" to "", "language" to "en", "license" to "unknown", "target" to "700", "batch" to "30000", "expiry" to "never", "creator" to "", "contact" to "", "keyName" to "Creator key"),
        val signingId: String? = null, val secretId: String? = null, val reviewId: String? = null, val keys: List<PublisherVault.Item> = emptyList(),
        val reviews: List<Review> = emptyList(), val ocrLanguage: OcrLanguage? = null, val vaultReady: Boolean = false, val busy: Boolean = false, val status: String = "", val result: Result? = null,
        val imported: Review? = null) {
        val illustratedReturn get() = imported?.kind == ReturnKind.ILLUSTRATED

        fun canContinue(encrypted: Boolean): Boolean {
            if (busy || imported?.kind == null || imported.id != reviewId) return false
            if (illustratedReturn) return !encrypted
            return fields["name"].orEmpty().isNotBlank() && (!encrypted || vaultReady)
        }

        fun beginImport() = copy(reviewId = null, result = null, imported = null)

        // Outgoing ZIPs have workspaces too. Only a checked return enables Continue.
        fun withCheckedReturn(review: Review?): State {
            if (review?.kind == null) return this
            return copy(reviewId = review.id, imported = review,
                fields = fields + ("name" to fields["name"].orEmpty().ifBlank { review.name }))
        }
    }
    data class Export(val file: File? = null, val item: PublisherVault.Item? = null, val reviewId: String? = null, val prompt: Boolean = false)
    var pendingExport: Export? = null
    var pendingKeyKind = "signing"
    var pendingBatch: Pair<String, String>? = null
    var state by mutableStateOf(State()); private set
    private val context = application.applicationContext
    private val files = BuilderFiles(context)
    val vault = PublisherVault(context)
    private val folder = File(context.filesDir, "builder/workspaces").apply { mkdirs() }
    private val executor = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private var cancelled = AtomicBoolean(false)
    private val running = AtomicReference<Thread?>(null)
    private var sequence = 0L
    init { executor.execute { try { val keys = vault.list(); val reviews = reviews(); main.post { state = state.copy(keys = keys, reviews = reviews, vaultReady = keys.any { it.kind == "signing" }) } } catch (_: Exception) { main.post { state = state.copy(status = "Saved keys could not be opened. Restore an exported backup if needed.") } } } }
    fun clearResult() { if (!state.busy) state = state.copy(result = null, status = "") }
    fun prepareVaultBackup(item: PublisherVault.Item, ready: (File) -> Unit) = submit("Preparing private key backup…") { _, output ->
        val secret = vault.record(item)
        val signing = vaultSigning(secret, vaultDatabase(secret))
        val file = File(output, "${BuilderCore.id(item.name)}-keys.json")
        file.writeText(JSONObject().put("format", "dataeater-vault-backup").put("version", 1)
            .put("name", item.name).put("content", secret).put("signing", vault.record(signing)).toString(2) + "\n")
        main.post { ready(file) }
        Result("Private backup prepared. Save it in secure storage.", file)
    }
    fun restoreVaultBackup(uri: Uri) = submit("Restoring secret key vault…") { _, output ->
        val bundle = files.record(uri)
        require(bundle.optString("format") == "dataeater-vault-backup" && bundle.optInt("version") == 1) { "Choose a DataEater vault backup." }
        val secret = bundle.getJSONObject("content")
        val signingRecord = bundle.getJSONObject("signing")
        BuilderCrypto.secretKey(secret); BuilderCrypto.validateKey(signingRecord)
        val oldPath = secret.optString("database_path")
        val oldFile = File(oldPath)
        val name = secret.getString("database")
        require(File(name).name == name && name.endsWith(".dataeater")) { "Invalid database name in backup." }
        val existing = if (oldPath.isNotBlank() && oldFile.canonicalPath.startsWith(folder.canonicalPath + File.separator) && oldFile.isFile) oldFile else File(DatabaseFiles.folder(), name)
        require(existing.isFile) { "Copy the matching private database into the DataEater folder before restoring its keys." }
        val database = File(output, name); existing.copyTo(database)
        val entries = BuilderCore.entries(database)
        val header = JSONObject(entries.getValue("manifest.json").toString(Charsets.UTF_8))
        require(header.getString("creator_public_key") == signingRecord.getString("public_key")) { "Backup does not match the database signing key." }
        val payload = com.dataeater.app.security.DeviceKeys.gcmDecrypt(BuilderCrypto.secretKey(secret), android.util.Base64.decode(header.getString("payload_nonce"), android.util.Base64.DEFAULT), entries.getValue("payload.enc"))
        require(JSONObject(payload.toString(Charsets.UTF_8)).optString("format") == "dataeater-payload") { "Backup does not match this database." }
        val signing = vault.save("Restored publisher", "signing", signingRecord)
        try {
            secret.put("signing_id", signing.id).put("database_path", database.absolutePath)
            val item = vault.save(name, "content", secret)
            main.post { state = state.copy(vaultReady = true) }
            Result("Secret key vault backup restored.", signing = signing, secret = item)
        } catch (error: Throwable) { vault.remove(signing); throw error }
    }
    fun ocr(language: OcrLanguage?) { if (!state.busy) state = state.copy(ocrLanguage = language) }
    fun field(key: String, value: String) { if (!state.busy) state = state.copy(fields = state.fields + (key to value)) }
    fun task(task: Task) { if (!state.busy) state = state.copy(task = task, result = null, status = "") }
    fun signing(id: String?) { if (!state.busy) state = state.copy(signingId = id) }
    fun secret(id: String?) { if (!state.busy) state = state.copy(secretId = id) }
    fun review(id: String) { if (!state.busy) state = state.copy(reviewId = id) }
    fun removeInput(uri: Uri) { if (!state.busy) state = state.copy(inputs = state.inputs.filterNot { it.uri == uri }) }
    fun documents(uris: List<Uri>) {
        if (state.busy) return
        uris.forEach(files::retainReadAccess)
        submit("Reading documents…") { _, _ ->
            val selected = uris.map(files::input)
            require(selected.all { files.supported(it.name) }) { "Choose PDF, TXT or Markdown documents." }
            require(state.inputs.size + selected.size <= 1000) { "Select a smaller document collection." }
            main.post { state = state.copy(inputs = (state.inputs + selected).distinctBy { it.uri }) }; null
        }
    }
    fun documentFolder(uri: Uri) {
        if (state.busy) return
        files.retainReadAccess(uri)
        submit("Reading folder…") { _, _ ->
            val selected = files.folder(uri)
            main.post { state = state.copy(inputs = (state.inputs + selected).distinctBy { it.uri }) }; null
        }
    }
    fun database(uri: Uri) = submit("Reading file…") { _, _ ->
        val selected = files.input(uri); main.post { state = state.copy(database = selected) }; null
    }
    fun importKey(uri: Uri, kind: String) = submit("Importing key…") { _, _ ->
        val record = files.record(uri); check(); val item = vault.save(files.input(uri).name, kind, record)
        main.post { state = if (kind == "signing") state.copy(signingId = item.id) else state.copy(secretId = item.id) }; null
    }
    fun importReview(uri: Uri) {
        if (state.busy) return
        state = state.beginImport()
        submit("Checking optimised ZIP…") { temp, output ->
            val archive = File(temp, "review.zip")
            files.copy(uri, archive, com.dataeater.app.data.IllustratedPacks.ARCHIVE_LIMIT)
            val reply = MobileReview.readReply(archive)
            if (reply != null || BuilderReview.isIllustrated(archive)) {
                val saved = if (reply == null) archive else File(temp, "illustrated-return.zip")
                val outcome = if (reply != null) {
                    progress("Matching descriptions to the original pages…")
                    MobileReview.assemble(reply, folder, saved)
                } else {
                    null
                }
                if (outcome?.waiting != null) return@submit Result("Reply checked. Choose another reply ZIP to continue.")
                val issues = outcome?.notes.orEmpty()
                val checked = File(output, "checked-illustrated.dataeater")
                val report = IllustratedPreparation.build(saved, checked)
                File(output, "checked.sha256").writeText(BuilderReview.fingerprint(checked))
                File(output, "checked-report.txt").writeText(report)
                val title = com.dataeater.app.data.DatabaseReader.readManifestOnly(checked).name
                val links = outcome?.components?.takeIf { it > 0 }?.let { " Component labels matched to diagrams: $it." }.orEmpty()
                val summary = if (outcome != null) "Matched ${outcome.count} pages on this phone. Original text preserved." else "Illustrated ZIP checked."
                val notes = if (issues.isEmpty()) "" else issues.joinToString("\n", prefix = "\nAI review notes\n")
                Result("$summary$links File checks cannot verify accuracy.$notes",
                    review = Review(output.name, title, ReturnKind.ILLUSTRATED))
            } else {
                val reviewFolder = File(output, "review")
                BuilderReview.unzip(archive, reviewFolder)
                val title = BuilderReview.read(reviewFolder).documents.first().title
                File(output, "review-name.txt").writeText(title)
                Result("Text ZIP checked. Original files and page markers verified.",
                    review = Review(output.name, title, ReturnKind.TEXT))
            }
        }
    }
    fun importReviewFolder(uri: Uri) = submit("Importing review folder…") { _, output ->
        val reviewFolder = File(output, "review"); files.copyReviewFolder(uri, reviewFolder)
        val imported = BuilderReview.read(reviewFolder); val title = imported.documents.first().title
        File(output, "review-name.txt").writeText(title); val review = Review(output.name, title)
        main.post { state = state.copy(reviewId = review.id, imported = null) }
        Result("Review imported. Originals and page markers verified.", review = review)
    }
    private fun options(snapshot: State): BuilderCore.Options {
        val target = snapshot.fields["target"].orEmpty().toIntOrNull() ?: error("Passage size must be a whole number.")
        require(target in 100..10000) { "Choose a passage size between 100 and 10000 characters." }
        return BuilderCore.Options(snapshot.fields["name"].orEmpty().trim(), snapshot.fields["description"].orEmpty(),
            snapshot.fields["language"].orEmpty().ifBlank { "en" }, snapshot.fields["license"].orEmpty().ifBlank { "unknown" }, snapshot.fields["publisher"].orEmpty(), target)
    }
    fun run(replaceContentKey: Boolean = false, legacyReview: Boolean = false) {
        val snapshot = state
        submit("${snapshot.task.action}…") { temp, output ->
            fun databaseFile(): File {
                val input = snapshot.database ?: error("Choose a database.")
                return File(temp, "input.dataeater").also { files.copy(input.uri, it, if (snapshot.task == Task.INSPECT) com.dataeater.app.data.IllustratedPacks.ARCHIVE_LIMIT else 64L * 1024 * 1024) }
            }
            fun signingRecord(): Pair<PublisherVault.Item, JSONObject> {
                val item = snapshot.keys.firstOrNull { it.id == snapshot.signingId && it.kind == "signing" } ?: error("Create or choose a signing key.")
                return item to vault.record(item)
            }
            when (snapshot.task) {
                Task.BUILD, Task.REVIEW -> {
                    require(snapshot.inputs.isNotEmpty()) { "Choose documents first." }
                    val documents = mutableListOf<BuilderCore.Document>(); var bytes = 0L
                    for ((index, input) in snapshot.inputs.withIndex()) {
                        check(); progress("Reading document ${index + 1} of ${snapshot.inputs.size}: ${input.name}")
                        val extracted = files.extract(input, temp, snapshot.ocrLanguage) { page, total, ocr ->
                            progress("File ${index + 1} of ${snapshot.inputs.size} · ${if (ocr) "Recognising scanned" else "Reading"} page $page of $total")
                        }; bytes += extracted.pages.sumOf { it.text.toByteArray().size.toLong() }
                        require(bytes <= BuilderCore.MAX_TEXT_BYTES) { "This collection is too large for the phone. Build smaller databases." }
                        documents.add(extracted)
                    }
                    if (snapshot.task == Task.REVIEW || legacyReview) {
                        val batch = snapshot.fields["batch"].orEmpty().toIntOrNull() ?: error("Batch size must be a whole number.")
                        require(batch in 1000..500000) { "Choose a batch size between 1000 and 500000 characters." }
                        val reviewFolder = File(output, "review"); val prompt = context.assets.open("builder/LLM_PROMPT.txt").bufferedReader().use { it.readText() }
                        BuilderReview.export(documents, reviewFolder, batch, prompt)
                        val title = snapshot.fields["name"].orEmpty().ifBlank { documents.first().title }; File(output, "review-name.txt").writeText(title)
                        Result("Review ready. Check each batch before building. Nothing was uploaded.", review = Review(output.name, title), quality = File(reviewFolder, "quality_report.json"))
                    } else {
                        val options = options(snapshot); val file = File(output, BuilderCore.id(options.name) + ".dataeater")
                        Result(BuilderCore.writeDatabase(documents, options, file), file, quality = qualityFile(documents, options, file, output))
                    }
                }
                Task.REVIEWED -> {
                    val review = reviewFolder(snapshot.reviewId ?: error("Choose a review workspace."))
                    val imported = BuilderReview.read(review); val options = options(snapshot); val file = File(output, BuilderCore.id(options.name) + ".dataeater")
                    val report = BuilderCore.writeDatabase(imported.documents, options, file)
                    Result(report + "\nNumeric text changed on ${imported.numericChanges} pages. Check those corrections against the original PDF.", file, quality = qualityFile(imported.documents, options, file, output))
                }
                Task.INSPECT -> {
                    val file = databaseFile(); val text = BuilderCore.inspect(file)
                    val entries = BuilderCore.entries(file)
                    val sources = entries["sources.json"]?.toString(Charsets.UTF_8)?.let { org.json.JSONArray(it) }
                    val reports = org.json.JSONArray()
                    if (sources != null) for (i in 0 until sources.length()) sources.getJSONObject(i).optJSONObject("preparation_quality")?.let { reports.put(it) }
                    if (reports.length() == 0) Result(text + "\nNo readable preparation report. Older files may not have one; private reports are encrypted.")
                    else {
                        val report = JSONObject().put("format", "dataeater-preparation-quality").put("version", 1).put("documents", reports).put("database_sha256", BuilderReview.fingerprint(file))
                        val saved = File(output, "quality.json").apply { writeText(report.toString(2) + "\n") }
                        Result(text + "\n" + BuilderQuality.summary(report), quality = saved)
                    }
                }
                Task.KEY -> {
                    val record = BuilderCrypto.createKey(); check()
                    val item = vault.save(snapshot.fields["keyName"].orEmpty().ifBlank { "Creator key" }, "signing", record)
                    main.post { state = state.copy(signingId = item.id) }
                    Result("Signing key created and stored privately. Export a secure backup.\n\nPublic key (safe to share):\n${record.getString("public_key")}", signing = item)
                }
                Task.ENCRYPT -> {
                    val input = databaseFile()
                    val signing = snapshot.keys.firstOrNull { it.id == snapshot.signingId && it.kind == "signing" }
                    val publicKey = snapshot.fields["publicKey"].orEmpty().trim().ifBlank {
                        signing?.let { vault.record(it).getString("public_key") } ?: error("Choose a signing key, or paste its public key in Advanced options.")
                    }
                    val selected = snapshot.keys.firstOrNull { it.id == snapshot.secretId && it.kind == "content" }
                    val file = File(output, BuilderCore.id(snapshot.database!!.name.substringBeforeLast('.')) + "-locked.dataeater")
                    val secret = BuilderCrypto.encrypt(input, file, snapshot.fields["creator"].orEmpty(), snapshot.fields["contact"].orEmpty(), publicKey, selected?.let(vault::record), replaceContentKey)
                    check(); val item = vault.save(file.nameWithoutExtension, "content", secret)
                    Result("Locked copy created. The content key is stored privately. Export a secure key backup before sharing the database.", file, signing = signing, secret = item)
                }
                Task.LICENCE -> {
                    val (_, key) = signingRecord(); val selected = snapshot.keys.firstOrNull { it.id == snapshot.secretId && it.kind == "content" } ?: error("Choose the database's content key.")
                    val code = BuilderCrypto.licence(databaseFile(), vault.record(selected), key, snapshot.fields["request"].orEmpty(), snapshot.fields["expiry"].orEmpty())
                    val file = File(output, "access-code.lic"); file.writeText(code)
                    Result("Access code ready. Save this file and send it only to the matching customer device. Expiry: ${BuilderCrypto.expiry(snapshot.fields["expiry"].orEmpty()) ?: "never"}.", file)
                }
            }
        }
    }
    fun setupVault() = submit("Creating secret key vault…") { _, _ ->
        val existing = vault.list().firstOrNull { it.kind == "signing" }
        val signing = existing ?: vault.save("Database publisher", "signing", BuilderCrypto.createKey())
        main.post { state = state.copy(vaultReady = true, signingId = signing.id) }
        Result("Secret key vault is ready. Save a secure backup before sharing a private database.")
    }
    fun removeKey(item: PublisherVault.Item) = submit("Removing saved key…") { _, _ ->
        vault.remove(item)
        Result("Saved key removed. Existing database files were preserved.")
    }
    internal fun checkFlagged(model: LocalPageCheck.Model) {
        if (state.busy) return
        val snapshot = state
        val prior = snapshot.result ?: return
        val rows = prior.pages?.rows ?: return
        if (rows.isEmpty() || prior.originalInputs.isEmpty()) return
        submit("Starting offline review…") { temp, output ->
            val file = File(output, "flagged-pages.json")
            val notes = mutableMapOf<PageSummary.Row, String>()
            var quiet = 0
            var skipped = 0
            file.bufferedWriter().use { writer ->
                val header = JSONObject().put("format", "dataeater-page-batch").put("version", 1)
                    .put("model", model.filename).put("verified", false)
                writer.write(header.toString().dropLast(1) + ",\"pages\":[")
                kotlinx.coroutines.runBlocking {
                    PageBatch.run(rows, { source, numbers ->
                        files.extract(prior.originalInputs[source], temp, snapshot.ocrLanguage,
                            reviewPages = numbers) { page, _, _ ->
                            progress("Reading file ${source + 1}, page $page · ${notes.size} of ${rows.size} done")
                        }
                    }, { LocalPageCheck.engine(context, model) }, ::check, ::progress) { row, status, text, data ->
                        if (notes.isNotEmpty()) writer.write(",")
                        writer.write(data.toString())
                        notes[row] = text
                        if (status == PageBatch.Status.QUIET) quiet++
                        if (status == PageBatch.Status.EMPTY || status == PageBatch.Status.TOO_LONG) skipped++
                    }
                }
                writer.write("]}")
            }
            val label = "${model.label} · ${rows.size - skipped} pages checked · ${rows.size - quiet - skipped} need a closer look · $skipped could not be checked"
            prior.copy(text = "$label. See Page review for details. Your database is unchanged.",
                batchReport = file, batchNotes = notes, batchLabel = label)
        }
    }

    internal fun checkPage(number: Int, model: LocalPageCheck.Model, row: PageSummary.Row? = null) {
        if (state.busy) return
        val snapshot = state
        val prior = snapshot.result
        if (row == null) state = state.copy(result = null)
        submit("Reading source for local review…") { temp, output ->
            val input = if (row == null) requireNotNull(snapshot.inputs.singleOrNull()) { "Choose one document to check." }
            else {
                require(prior?.pages?.rows?.contains(row) == true && number == row.page)
                requireNotNull(prior.originalInputs.getOrNull(row.source)) { "Choose the original file again." }
            }
            val doc = files.extract(input, temp, snapshot.ocrLanguage, reviewPage = number) { page, total, _ ->
                progress("Extracting text · page $page of $total")
            }
            require(row == null || doc.fingerprint == row.fingerprint) { "The source file changed. Build again before checking this page." }
            val page = requireNotNull(doc.pages.singleOrNull { it.number == number }) {
                "Page $number has no included text. Check the page number or enable OCR for scans."
            }
            val sections = LocalPageCheck.sections(page)
            val mechanical = LocalPageCheck.patternFlags(sections)
            check()
            progress("Verifying and loading ${model.label}…")
            val engine = LocalPageCheck.engine(context, model)
            val readings = try {
                kotlinx.coroutines.runBlocking {
                    engine.load()
                    sections.mapIndexed { index, section ->
                        check()
                        progress("Checking page $number · section ${index + 1} of ${sections.size}")
                        LocalPageCheck.read(engine, section)
                    }
                }
            } finally { engine.close() }
            check()
            val report = JSONObject().put("format", "dataeater-local-page-check").put("version", 1)
                .put("source_sha256", doc.fingerprint).put("page", number)
                .put("extracted_sha256", BuilderCore.sha(page.text.toByteArray()))
                .put("model", model.filename).put("verified", false)
                .put("pattern_flags", org.json.JSONArray(mechanical.map {
                    JSONObject().put("line", it.line).put("code", it.reason.name)
                }))
                .put("sections", org.json.JSONArray(readings.map { it.metadata() }))
            val file = File(output, "page-$number-check.json").apply { writeText(report.toString(2)) }
            val checked = Result("${input.name} · page $number · ${model.label}\n" +
                "Compare these suggestions with the original. Each section was checked separately. No edits were made.\n\n" +
                (if (mechanical.isEmpty()) "" else "Pattern checks\n" + mechanical.joinToString("\n") {
                    "Line ${it.line} · ${it.reason.hint}"
                } + "\n\n") + "Model suggestions\n" + readings.joinToString("\n\n") { it.summary() }, quality = file)
            if (row != null && prior != null) prior.copy(text = checked.text, checkReport = file) else checked
        }
    }

    internal fun createSimple(encrypted: Boolean, optimise: Boolean, reviewed: Boolean = false, local: LocalPageCheck.Model? = null, allPages: Boolean = false, custom: String? = null) {
        val snapshot = state
        if (!state.busy) state = state.copy(result = null, imported = snapshot.imported.takeIf { reviewed })
        submit(if (optimise && !reviewed) "Preparing optimisation ZIP…" else "Creating database…") { temp, output ->
            if (reviewed) require(snapshot.imported != null && snapshot.imported.id == snapshot.reviewId) {
                "Choose a checked optimisation ZIP first."
            }
            if (!reviewed || !snapshot.illustratedReturn) require(options(snapshot).name.isNotBlank()) { "Enter a database name." }
            val directory = outputFolder()
            require((directory.isDirectory || directory.mkdirs()) && directory.canWrite()) { "Grant DataEater folder access in Settings first." }
            if (reviewed && snapshot.illustratedReturn) {
                require(!encrypted) { "Illustrated encryption is not supported. Turn off Encrypt to save this illustrated pack; no media or keys were changed." }
                val id = snapshot.reviewId ?: error("Choose the returned AI ZIP first.")
                require(Regex("[a-f0-9-]{36}").matches(id)) { "Invalid workspace." }
                val artifact = File(folder, "$id/checked-illustrated.dataeater")
                val expected = File(folder, "$id/checked.sha256").readText()
                val report = File(folder, "$id/checked-report.txt").readText()
                val title = com.dataeater.app.data.DatabaseReader.readManifestOnly(artifact).name
                val target = unusedVisible(directory, BuilderCore.id(title) + ".dataeater")
                check(); saveVisible(artifact, directory, target, expected)
                return@submit Result("Saved ${target.name} in /sdcard/DataEater.\n$report", target)
            }
            val docs = if (reviewed) {
                BuilderReview.read(reviewFolder(snapshot.reviewId ?: error("Choose the returned optimisation ZIP first."))).documents
            } else {
                require(snapshot.inputs.isNotEmpty()) { "Choose files first." }
                var bytes = 0L
                snapshot.inputs.mapIndexed { index, input ->
                    check(); progress("Reading file ${index + 1} of ${snapshot.inputs.size}")
                    files.extract(input, temp, snapshot.ocrLanguage) { page, total, ocr ->
                        progress("File ${index + 1} of ${snapshot.inputs.size} · ${if (ocr) "Recognising scanned" else "Reading"} page $page of $total")
                    }.also {
                        bytes += it.pages.sumOf { p -> p.text.toByteArray().size.toLong() }
                        require(bytes <= BuilderCore.MAX_TEXT_BYTES) { "Choose a smaller collection of files." }
                    }
                }
            }
            if (optimise && !reviewed) {
                val review = File(output, "review")
                val prompt = context.assets.open("builder/LLM_PROMPT.txt").bufferedReader().use { it.readText() }
                BuilderReview.export(docs, review, 30000, prompt)
                val manifest = JSONObject(File(review, "review.json").readText())
                val originals = File(review, "sources").apply { mkdirs() }
                var sourceBytes = 0L
                for ((index, input) in snapshot.inputs.withIndex()) {
                    val name = "source-${index + 1}." + input.name.substringAfterLast('.').lowercase()
                    val source = File(originals, name)
                    files.copy(input.uri, source)
                    sourceBytes += source.length(); require(sourceBytes <= 480L * 1024 * 1024) { "Choose a smaller collection for optimisation." }
                    require(BuilderReview.fingerprint(source) == docs[index].fingerprint) { "An input changed during preparation. Choose it again." }
                    manifest.getJSONArray("documents").getJSONObject(index).put("original_file", name)
                }
                File(review, "review.json").writeText(manifest.toString(2) + "\n")
                val title = options(snapshot).name
                val mobile = MobileReview.eligible(docs, encrypted)
                File(output, "review-name.txt").writeText(title)
                val selected = if (mobile) {
                    val promptText = context.assets.open("builder/MOBILE_REVIEW.txt").bufferedReader().use { it.readText() }
                    File(review, "LLM_PROMPT.txt").writeText(promptText)
                    File(review, "README.md").writeText("Follow LLM_PROMPT.txt for this illustrated review. Return only reply.json in a ZIP. Keep the original Android app data to finish on the same phone.")
                    MobileReviewPdf.prepare(output, title, promptText, docs.single(), allPages, ::progress)
                } else {
                    File(review, "AI_PACK_GUIDE.md").writeBytes(context.assets.open("builder/AI_PACK_GUIDE.md").use { it.readBytes() })
                    emptyList()
                }
                val zip = File(if (mobile) temp else output, BuilderCore.id(title) + "-optimisation.zip")
                if (mobile && docs.single().totalPages > MobileBatches.SIZE) ManualSheets.zip(review, zip, selected)
                else BuilderReview.zip(review, zip)
                val saved = saveVisible(zip, directory)
                main.post { state = state.copy(reviewId = output.name) }
                val instructions = if (mobile) {
                    "Included ${selected.size} images. The phone keeps ${docs.single().pages.size} readable pages of ${docs.single().totalPages} for search. Ask an AI that can inspect images and create ZIPs to follow LLM_PROMPT.txt. Choose its reply ZIP on this phone. Keep DataEater and its app data until you finish."
                } else {
                    "Standard text review. For illustrations, use one readable PDF and turn off Encrypt. Try OCR for scans."
                }
                Result("Saved ${saved.name} with unencrypted source material. $instructions", saved,
                    Review(output.name, title), quality = File(review, "quality_report.json"))
            } else {
                val options = options(snapshot)
                val plain = File(temp, "plain.dataeater")
                val pages = PageSummary.from(docs)
                val index = if (custom != null && !reviewed) kotlinx.coroutines.runBlocking {
                    val file = requireNotNull(ModelFiles.existingModel(custom)) { "GGUF model missing." }
                    require(Gguf.custom(file))
                    val pin = requireNotNull(Gguf.trusted(context, file)) { "Load and verify this GGUF in Model settings first." }
                    LocalIndex.run(docs, "$custom:$pin", File(context.cacheDir, "local-index-v1"),
                        { LocalEngineFactory.create(context, file, false) }, ::check, ::progress)
                } else if (local != null && !reviewed) kotlinx.coroutines.runBlocking {
                    LocalIndex.run(docs, local.filename, File(context.cacheDir, "local-index-v1"),
                        { LocalPageCheck.engine(context, local) }, ::check, ::progress)
                } else null
                val report = BuilderCore.writeDatabase(docs, options, plain, index?.titles.orEmpty()) +
                    (index?.let { "\n${custom ?: local?.label} · ${it.titles.size} page headings indexed from ${it.attempted} candidate pages. ${it.rejected} unclear replies skipped. Source text unchanged." } ?: "")
                val name = BuilderCore.id(options.name) + (if (encrypted) "-priv" else "") + ".dataeater"
                val target = unusedVisible(directory, name)
                val artifact = File(output, target.name)
                var secretItem: PublisherVault.Item? = null
                var signingItem: PublisherVault.Item? = null
                if (encrypted) {
                    signingItem = vault.list().firstOrNull { it.id == snapshot.signingId && it.kind == "signing" }
                        ?: vault.list().firstOrNull { it.kind == "signing" } ?: error("Set up the secret key vault first.")
                    val secret = BuilderCrypto.encrypt(plain, artifact, snapshot.fields["creator"].orEmpty(), snapshot.fields["contact"].orEmpty(), vault.record(signingItem).getString("public_key"))
                    secret.put("signing_id", signingItem.id).put("database_path", artifact.absolutePath)
                    // Preserve keys before publishing any encrypted database.
                    secretItem = vault.save(target.name, "content", secret)
                } else plain.copyTo(artifact)
                val quality = try { qualityFile(docs, options, artifact, output) } catch (error: Throwable) { secretItem?.let(vault::remove); throw error }
                check()
                try {
                    saveVisible(artifact, directory, target)
                } catch (error: Throwable) {
                    secretItem?.let(vault::remove)
                    throw error
                }
                Result("Saved ${target.name} in /sdcard/DataEater.\n$report" + if (encrypted) "\nPrivate database key stored in the secret key vault." else "", target, signing = signingItem, secret = secretItem, quality = quality,
                    pages = pages, originalInputs = if (reviewed) emptyList() else snapshot.inputs)
            }
        }
    }
    private fun qualityFile(docs: List<BuilderCore.Document>, options: BuilderCore.Options, artifact: File, output: File): File {
        val report = BuilderQuality.report(docs, options).put("database_sha256", BuilderReview.fingerprint(artifact))
        return File(output, artifact.name + ".quality.json").apply { writeText(report.toString(2) + "\n") }
    }
    private fun unusedVisible(directory: File, name: String): File {
        var target = File(directory, name); var number = 2
        while (target.exists()) target = File(directory, name.substringBeforeLast('.') + "-${number++}." + name.substringAfterLast('.'))
        return target
    }
    private fun saveVisible(file: File, directory: File, target: File = unusedVisible(directory, file.name), expected: String? = null): File {
        MediaArchive.checkSpace(directory, file.length())
        val digest = expected?.let { java.security.MessageDigest.getInstance("SHA-256") }
        val stage = File.createTempFile(".builder-", ".tmp", directory)
        try {
            file.inputStream().use { input -> java.io.FileOutputStream(stage).use { output ->
                val buffer = ByteArray(65536)
                while (true) { check(); val count = input.read(buffer); if (count < 0) break; digest?.update(buffer, 0, count); output.write(buffer, 0, count) }
                output.fd.sync()
            } }
            if (digest != null) require(digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) } == expected) {
                "Reviewed pack changed. Import the reply again."
            }
            check(); require(!target.exists()) { "The destination already exists. Retry to create a new copy." }
            Files.move(stage.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
            return target
        } finally { stage.delete() }
    }
    private fun vaultDatabase(secret: JSONObject): File {
        val path = secret.optString("database_path")
        if (path.isNotBlank()) {
            val stored = File(path)
            if (stored.isFile && stored.canonicalPath.startsWith(folder.canonicalPath + File.separator)) return stored
        }
        val name = secret.getString("database")
        require(File(name).name == name && name.endsWith(".dataeater")) { "Invalid stored database name." }
        val candidates = folder.listFiles().orEmpty().filter(File::isDirectory).map { File(it, name) } + File(DatabaseFiles.folder(), name)
        return candidates.firstOrNull { candidate ->
            candidate.isFile && runCatching {
                val entries = BuilderCore.entries(candidate)
                val manifest = JSONObject(entries.getValue("manifest.json").toString(Charsets.UTF_8))
                com.dataeater.app.security.DeviceKeys.gcmDecrypt(BuilderCrypto.secretKey(secret),
                    android.util.Base64.decode(manifest.getString("payload_nonce"), android.util.Base64.DEFAULT), entries.getValue("payload.enc"))
            }.isSuccess
        } ?: error("Copy the matching private database into the DataEater folder first.")
    }
    private fun vaultSigning(secret: JSONObject, database: File): PublisherVault.Item {
        val manifest = JSONObject(BuilderCore.entries(database).getValue("manifest.json").toString(Charsets.UTF_8))
        val public = manifest.getString("creator_public_key")
        return vault.list().firstOrNull { it.kind == "signing" && vault.record(it).optString("public_key") == public }
            ?: error("The signing key is missing. Restore its key backup first.")
    }
    fun licenceFor(item: PublisherVault.Item, request: String, expiry: String) = submit("Creating licence key…") { _, output ->
        val secret = vault.record(item)
        val database = vaultDatabase(secret)
        val signing = vaultSigning(secret, database)
        val code = BuilderCrypto.licence(database, secret, vault.record(signing), request, expiry)
        val file = File(output, "${BuilderCore.id(item.name)}-access.lic").apply { writeText(code) }
        Result("Licence key created for the matching phone. Save it and send it to that phone's user.", file)
    }
    private fun progress(message: String) { main.post { if (state.busy) state = state.copy(status = message) } }
    private fun check() { if (cancelled.get()) throw InterruptedException("Cancelled"); BuilderCore.checkpoint() }
    private fun reviews(): List<Review> = folder.listFiles().orEmpty().filter { File(it, "review/review.json").isFile }.map {
        Review(it.name, File(it, "review-name.txt").takeIf(File::isFile)?.readText()?.take(200) ?: "Review",
            pending = runCatching { MobileBatches.pending(it) }.getOrNull())
    }.sortedBy { it.name }
    fun reviewFolder(id: String): File {
        require(Regex("[a-f0-9-]{36}").matches(id)) { "Invalid workspace." }
        return File(folder, "$id/review").also { require(it.isDirectory) { "The review workspace was not found." } }
    }
    fun batches(id: String): List<String> = File(reviewFolder(id), "reviewed").listFiles().orEmpty().filter { it.isFile }.map { it.name }.sorted()
    fun readBatch(id: String, name: String, original: Boolean = false): String = BuilderReview.safe(File(reviewFolder(id), if (original) "original" else "reviewed"), name).inputStream().use {
        BuilderCore.bounded(it, 2L * 1024 * 1024).toString(Charsets.UTF_8)
    }
    fun saveBatch(id: String, name: String, text: String) = submit("Saving reviewed text…") { _, _ ->
        val original = BuilderReview.parse(readBatch(id, name, true)); val edited = BuilderReview.parse(text)
        require(original.map { it.number } == edited.map { it.number }) { "Keep every original page marker in order." }
        require(original.zip(edited).all { it.first.text.isEmpty() || it.second.text.isNotEmpty() }) { "A reviewed page cannot be empty." }
        require(text.toByteArray().size <= 2 * 1024 * 1024) { "Use a smaller review batch." }
        val file = BuilderReview.safe(File(reviewFolder(id), "reviewed"), name)
        val staging = File(file.parentFile, ".${UUID.randomUUID()}.tmp")
        try { staging.writeText(text); check(); Files.move(staging.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE) } finally { staging.delete() }
        Result("Reviewed batch saved. Verify numbers, units, warnings and identifiers against the original.", review = state.reviews.firstOrNull { it.id == id })
    }
    fun importBatch(id: String, name: String, uri: Uri) = submit("Importing reviewed batch…") { temp, _ ->
        val file = File(temp, "batch.txt"); files.copy(uri, file, 2L * 1024 * 1024)
        val text = file.readText().replace("\r\n", "\n").replace('\r', '\n')
        val original = BuilderReview.parse(readBatch(id, name, true)); val edited = BuilderReview.parse(text)
        require(original.map { it.number } == edited.map { it.number } && original.zip(edited).all { it.first.text.isBlank() || it.second.text.isNotBlank() }) { "Keep all original page markers and complete page text." }
        val target = BuilderReview.safe(File(reviewFolder(id), "reviewed"), name)
        val staging = File(target.parentFile, ".${UUID.randomUUID()}.tmp")
        try { staging.writeText(text); check(); Files.move(staging.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE) } finally { staging.delete() }
        Result("Reviewed batch imported. Check technical corrections before building.", review = state.reviews.firstOrNull { it.id == id })
    }
    fun readNote(id: String, name: String): String = BuilderReview.safe(File(reviewFolder(id), "notes"), name)
        .takeIf(File::isFile)?.readText().orEmpty()
    fun saveNote(id: String, name: String, text: String) = submit("Saving notes…") { _, _ ->
        require(text.toByteArray().size <= 2 * 1024 * 1024) { "Use a shorter note." }
        val parent = File(reviewFolder(id), "notes").apply { mkdirs() }
        val target = BuilderReview.safe(parent, name); val stage = File(parent, ".${UUID.randomUUID()}.tmp")
        try { stage.writeText(text); check(); Files.move(stage.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE) } finally { stage.delete() }
        Result("Notes saved separately from the reviewed text.", review = state.reviews.firstOrNull { it.id == id })
    }
    fun export(uri: Uri, file: File? = null, item: PublisherVault.Item? = null, reviewId: String? = null, prompt: Boolean = false) = submit("Saving file…") { temp, _ ->
        val source = when {
            item != null -> File(temp, if (item.kind == "signing") "creator.key" else "content.secret").also { it.writeText(vault.record(item).toString(2) + "\n") }
            reviewId != null -> File(temp, "review.zip").also { BuilderReview.zip(reviewFolder(reviewId), it) }
            prompt -> File(temp, "LLM_PROMPT.txt").also { it.writeBytes(context.assets.open("builder/LLM_PROMPT.txt").use { stream -> stream.readBytes() }) }
            else -> file ?: error("There is no result to save.")
        }
        check(); require(state.inputs.none { it.uri == uri } && state.database?.uri != uri) { "Choose a new file so the input is preserved." }
        try {
            context.contentResolver.openOutputStream(uri, "w")?.use { output -> source.inputStream().use { input ->
                val buffer = ByteArray(65536)
                while (true) { check(); val count = input.read(buffer); if (count < 0) break; output.write(buffer, 0, count) }
            } } ?: error("The chosen file could not be written.")
        } catch (error: Exception) {
            // SAF exports are new files. Remove incomplete output if the provider permits it.
            try { android.provider.DocumentsContract.deleteDocument(context.contentResolver, uri) } catch (_: Exception) { }
            throw error
        }
        null
    }
    fun useDatabase(file: File, onReady: (File) -> Unit) = submit("Adding database…") { _, _ ->
        BuilderCore.inspect(file); val destination = DatabaseFiles.folder()
        require(destination.isDirectory && destination.canWrite()) { "Grant DataEater folder access in Settings, or save the database with Save file." }
        var target = File(destination, file.name); var index = 2
        while (target.exists()) { target = File(destination, file.nameWithoutExtension + "-${index++}.dataeater") }
        val stage = File(destination, ".builder-${UUID.randomUUID()}.tmp")
        try { file.copyTo(stage); check(); Files.move(stage.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE) } finally { stage.delete() }
        main.post { onReady(target) }; null
    }
    private fun submit(label: String, block: (File, File) -> Result?) {
        if (state.busy) return
        sequence++; val own = sequence; val token = AtomicBoolean(false); cancelled = token
        state = state.copy(busy = true, status = label)
        // A short operation must not stop a service whose foreground start is still pending.
        val work = Runnable {
            Thread.interrupted(); running.set(Thread.currentThread())
            val temp = File(context.cacheDir, "builder-${UUID.randomUUID()}").apply { mkdirs() }
            val output = File(folder, UUID.randomUUID().toString()).apply { mkdirs() }
            var result: Result? = null; var message = "Finished."; var success = false
            try {
                check(); result = block(temp, output); check(); success = true
            } catch (_: InterruptedException) { message = "Cancelled. Existing workspaces and keys were preserved." }
            catch (error: Throwable) {
                message = if (token.get()) "Cancelled. Existing workspaces and keys were preserved." else
                    if (error is OutOfMemoryError || error is StackOverflowError) "This document is too complex for the phone. Use smaller files or the Linux builder." else "Could not finish: ${error.message ?: "Choose the file again and try a smaller document."}"
            } finally {
                temp.deleteRecursively(); if (!success || output.listFiles().isNullOrEmpty()) output.deleteRecursively()
                running.set(null); Thread.interrupted()
                context.stopService(android.content.Intent(context, BuilderService::class.java))
                BuilderService.cancelOperation = null
                val keys = try { vault.list() } catch (_: Exception) { emptyList() }; val reviews = try { reviews() } catch (_: Exception) { emptyList() }
                main.post {
                    if (sequence != own) return@post
                    val completed = result.takeIf { success }
                    state = state.copy(busy = false, status = message, result = completed ?: state.result,
                        keys = keys, reviews = reviews).withCheckedReturn(completed?.review)
                }
            }
        }
        BuilderService.cancelOperation = ::cancel
        BuilderService.onReady = { executor.execute(work) }
        try {
            context.startForegroundService(android.content.Intent(context, BuilderService::class.java))
        } catch (_: Exception) {
            BuilderService.onReady = null
            BuilderService.cancelOperation = null
            state = state.copy(busy = false, status = "Keep the app open and try again to start background preparation.")
        }
    }

    fun cancel() { cancelled.set(true); running.get()?.interrupt(); if (state.busy) state = state.copy(status = "Cancelling…") }
    fun clearForm() { if (!state.busy) state = State(keys = state.keys, reviews = state.reviews) }
    companion object {
        @Volatile private var instance: BuilderViewModel? = null
        fun get(application: Application): BuilderViewModel = instance ?: synchronized(this) {
            instance ?: BuilderViewModel(application).also { instance = it }
        }
    }
    override fun onCleared() { cancel(); executor.shutdown(); super.onCleared() }
}
