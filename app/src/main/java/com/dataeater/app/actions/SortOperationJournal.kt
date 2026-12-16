package com.dataeater.app.actions

import java.io.File
import java.io.FileOutputStream
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.security.MessageDigest
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

/** Private evidence of approved native operations. Loading it never grants permission to execute. */
internal class SortOperationJournal(directory: File, scope: String,
    private val syncDirectory: (File) -> Unit = { folder -> FileChannel.open(folder.toPath(), StandardOpenOption.READ).use { it.force(true) } },
    private val fault: (String) -> Unit = {}) {
    companion object {
        private val lock = Any()
        private val states = setOf("planned", "intent", "done", "kept", "not_moved", "uncertain", "undo_intent", "undone")
        private val unresolved = setOf("intent", "undo_intent", "uncertain")
        private fun hash(text: String) = MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
    }
    data class Step(val source: SortedExecution.Node, val state: String = "planned", val target: String? = null,
        val sha256: String? = null, val result: SortedExecution.Node? = null, val note: String = "Not attempted", val sourceKey: String? = null, val resultKey: String? = null) {
        val label: String get() = when(state) {
            "done" -> "Changed"; "undone" -> "Undone"; "kept" -> "Kept"; "not_moved", "planned" -> "Not moved"
            else -> "Needs checking"
        }
    }
    data class Batch(val id: String, val root: String, val renameOnly: Boolean, val steps: List<Step>, val revision: Int = 0) {
        val needsCheck get() = steps.any { it.state in unresolved }
        val changed get() = steps.count { it.state == "done" }
        val undone get() = steps.count { it.state == "undone" }
        val undoable get() = steps.any { it.state == "done" && it.sha256 != null && it.result != null && it.resultKey != null }
    }
    private val file = File(directory, hash(scope) + ".json")
    private fun node(value: SortedExecution.Node) = JSONObject().put("id", value.id).put("name", value.name).put("size", value.size).put("modified", value.modified)
    private fun node(value: JSONObject): SortedExecution.Node {
        val id=value.getString("id");val name=value.getString("name");val size=value.getLong("size");val modified=value.getLong("modified")
        require(id.length in 1..8192 && ActionPacks.safeName(name) && size>=0)
        val path=java.nio.file.Paths.get(id);require(path.isAbsolute && path.normalize()==path && path.fileName.toString()==name)
        return SortedExecution.Node(id,name,false,size,modified)
    }
    fun last(): Batch? = synchronized(lock) {
        if(!file.exists())return@synchronized null
        require(file.length() in 1..262144) { "Operation record is invalid. No recovery changes were made." }
        val text=file.readText();ActionJson.check(text);val value=JSONObject(text)
        require(value.getString("format")=="dataeater-sort-operation" && value.getInt("version")==1)
        val id=value.getString("id");UUID.fromString(id);val root=value.getString("root");require(root.length in 1..8192)
        val rootPath=java.nio.file.Paths.get(root);require(rootPath.isAbsolute && rootPath.normalize()==rootPath)
        val rows=value.getJSONArray("steps");require(rows.length() in 1..SorterBatchMemory.BATCH_SIZE)
        val steps=(0 until rows.length()).map { i ->
            val row=rows.getJSONObject(i);val state=row.getString("state");require(state in states)
            val target=row.optString("target").takeIf { it.isNotBlank() };require(target==null || target.length<=8192)
            val digest=row.optString("sha256").takeIf { it.isNotBlank() };require(digest==null || digest.matches(Regex("[a-f0-9]{64}")))
            Step(node(row.getJSONObject("source")),state,target,digest,row.optJSONObject("result")?.let(::node),row.optString("note").take(240),row.optString("source_key").takeIf { it.isNotBlank() }?.also { require(it.length<=512) },row.optString("result_key").takeIf { it.isNotBlank() }?.also { require(it.length<=512) })
        }
        require(steps.map { it.source.id }.distinct().size==steps.size)
        for(step in steps) {
            require(java.nio.file.Paths.get(step.source.id).startsWith(rootPath) && step.source.id!=root)
            step.target?.let { val path=java.nio.file.Paths.get(it);require(path.isAbsolute && path.normalize()==path && path.startsWith(rootPath) && it!=step.source.id) }
            step.result?.let { require(it.id==if(step.state=="undone")step.source.id else step.target) }
        }
        Batch(id,root,value.getBoolean("rename_only"),steps,value.getInt("revision").also { require(it in 0..10000) })
    }
    private fun save(batch: Batch) {
        val rows=JSONArray(batch.steps.map { step -> JSONObject().put("source",node(step.source)).put("state",step.state).put("note",step.note.take(240)).apply {
            step.target?.let { put("target",it) };step.sha256?.let { put("sha256",it) };step.result?.let { put("result",node(it)) };step.sourceKey?.let { put("source_key",it) };step.resultKey?.let { put("result_key",it) }
        } })
        val bytes=JSONObject().put("format","dataeater-sort-operation").put("version",1).put("id",batch.id).put("root",batch.root)
            .put("rename_only",batch.renameOnly).put("revision",batch.revision).put("steps",rows).toString().toByteArray()
        require(bytes.size<=262144 && (file.parentFile!!.isDirectory || file.parentFile!!.mkdirs()))
        val temporary=File(file.parentFile,file.name+".tmp")
        try {
            fault("before_write")
            FileOutputStream(temporary).use { it.write(bytes);it.fd.sync() }
            Files.move(temporary.toPath(),file.toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING)
            syncDirectory(file.parentFile!!)
        } finally { temporary.delete() }
    }
    fun begin(io: LocalSortBackend, moves: List<SortedExecution.Move>): Batch = synchronized(lock) {
        require(moves.size in 1..SorterBatchMemory.BATCH_SIZE && moves.map { it.source.id }.distinct().size==moves.size)
        require(last()?.needsCheck != true) { "Check the previous operation before applying more changes." }
        moves.forEach { require(io.current(it.source)==it.source && ActionPacks.safeName(it.name)) }
        Batch(UUID.randomUUID().toString(),io.root,io.renameOnly,moves.map { Step(it.source,sourceKey=io.fileKey(it.source)) }).also(::save)
    }
    private fun update(id: String, source: String, edit: (Step) -> Step): Batch = synchronized(lock) {
        val old=requireNotNull(last());require(old.id==id)
        require(old.steps.count { it.source.id==source }==1)
        old.copy(steps=old.steps.map { if(it.source.id==source)edit(it) else it },revision=old.revision+1).also(::save)
    }
    private fun checkRoot(batch: Batch, io: LocalSortBackend) {
        require(batch.root==io.root && batch.renameOnly==io.renameOnly) { "This operation belongs to another source folder." }
    }
    fun observer(batch: Batch, io: LocalSortBackend, checkpoint: (Step) -> Unit, progress: (Int,Int) -> Unit, cancelled: () -> Unit): LocalSortBackend.Observer {
        checkRoot(batch,io)
        return object: LocalSortBackend.Observer {
            override fun before(source: SortedExecution.Node, from: String, to: String, name: String) {
                cancelled();val current=requireNotNull(last());checkRoot(current,io);require(current.id==batch.id)
                val step=current.steps.single { it.source.id==source.id };require(step.source==source && step.state=="planned")
                require(step.sourceKey==null || io.fileKey(source)==step.sourceKey) { "Source identity changed." }
                val target=File(to,name).path;io.validateRecordedPair(source.id,target)
                val digest=io.contentHash(source,cancelled)
                cancelled();update(batch.id,source.id) { it.copy(state="intent",target=target,sha256=digest,note="Result not yet verified") }
                fault("intent");progress(current.steps.indexOf(step)+1,current.steps.size)
            }
            override fun after(source: SortedExecution.Node, result: SortedExecution.Node) {
                fault("applied")
                val current=requireNotNull(last());val step=current.steps.single { it.source.id==source.id }
                require(step.state=="intent" && step.target==result.id && io.recordedNode(source.id)==null && io.recordedNode(result.id)==result)
                require(step.sourceKey==null || io.fileKey(result)==step.sourceKey) { "Moved file identity changed." }
                if(step.sha256!=null)require(io.contentHash(result,cancelled)==step.sha256) { "Moved contents could not be verified." }
                val saved=update(batch.id,source.id) { it.copy(state="done",result=result,note="Move verified",resultKey=io.fileKey(result)) }
                fault("committed");checkpoint(saved.steps.single { it.source.id==source.id })
            }
        }
    }
    fun finish(id: String, result: SortedExecution.Result): Batch = synchronized(lock) {
        val batch=requireNotNull(last());require(batch.id==id)
        batch.copy(steps=batch.steps.map { step -> when {
            step.state=="planned" && step.source.name in result.skipped -> step.copy(state="kept",note=result.skipped.getValue(step.source.name))
            step.state=="planned" -> step.copy(state="not_moved",note="No file operation attempted")
            step.state=="intent" -> step.copy(state="uncertain",note="Location needs checking")
            else -> step
        } },revision=batch.revision+1).also(::save)
    }
    /** Read-only inspection of user files; never retries a move or restores approval. */
    fun recover(io: LocalSortBackend, cancelled: () -> Unit = {}): Batch? = synchronized(lock) {
        val batch=last() ?: return@synchronized null;checkRoot(batch,io)
        val steps=batch.steps.map { step ->
            cancelled()
            if(step.state=="planned")return@map step.copy(state="not_moved",note="Interrupted before a file operation")
            if(step.state !in unresolved)return@map step
            try {
                val target=requireNotNull(step.target);io.validateRecordedPair(step.source.id,target)
                val source=io.recordedNode(step.source.id);val destination=io.recordedNode(target)
                val digest=step.sha256
                fun matches(node: SortedExecution.Node): Boolean = node.size==step.source.size && node.modified==step.source.modified &&
                    (step.sourceKey==null || io.fileKey(node)==step.sourceKey) &&
                    (if(digest==null)step.sourceKey!=null else io.contentHash(node,cancelled)==digest)
                when {
                    source==null && destination!=null && matches(destination) ->
                        step.copy(state="done",result=destination,resultKey=io.fileKey(destination),note="Verified at destination after interruption")
                    destination==null && source!=null && matches(source) ->
                        step.copy(state=if(step.state=="undo_intent")"undone" else "not_moved",result=if(step.state=="undo_intent")source else null,note="Verified at original location")
                    else -> step.copy(state=if(step.state=="undo_intent")"undo_intent" else "uncertain",note="Missing, changed or conflicting files; inspect manually")
                }
            } catch(cancelled:java.util.concurrent.CancellationException) { throw cancelled }
            catch(_:Exception) { step.copy(state=if(step.state=="undo_intent")"undo_intent" else "uncertain",note="Access or contents could not be verified; inspect manually") }
        }
        batch.copy(steps=steps,revision=batch.revision+1).also(::save)
    }
    /** This inverse is limited to the last recorded batch and requires a fresh native UI confirmation. */
    fun undo(io: LocalSortBackend, expected: Batch, cancelled: () -> Unit = {}, progress: (Int,Int) -> Unit = {_,_->}, checkpoint: (Step) -> Unit = {}): Batch = synchronized(lock) {
        var batch=requireNotNull(last());require(batch.id==expected.id && batch.revision==expected.revision) { "Operation changed. Review it again." };checkRoot(batch,io)
        require(!batch.needsCheck) { "Check the interrupted operation first." }
        val candidates=batch.steps.filter { it.state=="done" && it.sha256!=null && it.result!=null && it.resultKey!=null }
        require(candidates.isNotEmpty()) { "No verified unchanged files are available to undo." }
        for((index,step) in candidates.withIndex()) {
            cancelled();progress(index+1,candidates.size)
            try {
                val target=requireNotNull(step.target);io.validateRecordedPair(step.source.id,target)
                val current=requireNotNull(io.recordedNode(target));require(current==step.result && io.fileKey(current)==step.resultKey && io.contentHash(current,cancelled)==step.sha256)
                require(io.recordedNode(step.source.id)==null) { "Original filename is occupied." }
                batch=update(batch.id,step.source.id) { it.copy(state="undo_intent",note="Undo result not yet verified") };fault("undo_intent")
                val restored=io.restoreReviewed(current,step.source.id,requireNotNull(step.sha256),cancelled);fault("undo_applied")
                require(io.recordedNode(target)==null && io.recordedNode(step.source.id)==restored && io.contentHash(restored,cancelled)==step.sha256)
                batch=update(batch.id,step.source.id) { it.copy(state="undone",result=restored,note="Original location restored") };checkpoint(batch.steps.single { it.source.id==step.source.id })
            } catch(cancelled:java.util.concurrent.CancellationException) { throw cancelled }
            catch(_:Exception) {
                batch=update(batch.id,step.source.id) { it.copy(note="Undo not verified: changed file, collision or lost access") }
                if(batch.needsCheck)break
            }
        }
        batch
    }
    /** Only committed facts update per-chat memory; a journal never recreates a proposal or consent. */
    fun syncMemory(io: LocalSortBackend, memory: SorterBatchMemory) {
        val batch=last() ?: return;checkRoot(batch,io)
        batch.steps.filter { it.target!=null }.forEach { io.validateRecordedPair(it.source.id,requireNotNull(it.target),requireParents=false) }
        batch.steps.filter { it.state=="done" && it.result!=null }.forEach { memory.recordRecovered(it.source,requireNotNull(it.result),false) }
        batch.steps.filter { it.state=="undone" && it.result!=null }.forEach { memory.recordRecovered(it.source,requireNotNull(it.result),true) }
    }
}
