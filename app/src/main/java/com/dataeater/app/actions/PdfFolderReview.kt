package com.dataeater.app.actions

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.coroutineContext
import org.json.JSONArray
import org.json.JSONObject

/** Private result checkpoints, never content, consent or execution approval. Confirm rechecks full hashes. */
internal class PdfFolderReview(private val directory:File,root:String,private val profile:String) {
    companion object {
        const val MAX_RECORDS=RepeatSortPlanning.MAX_ITEMS
        private fun digest(value:String)=MessageDigest.getInstance("SHA-256").digest(value.toByteArray()).joinToString(""){"%02x".format(it)}
    }
    private val file=File(directory,digest(root)+".json")
    private val records=linkedMapOf<String,JSONObject>()
    init {
        if(file.isFile && file.length()<=2_000_000)runCatching {
            val a=JSONArray(file.readText());require(a.length()<=MAX_RECORDS)
            for(i in 0 until a.length()){val o=a.getJSONObject(i);records[o.getString("key")]=o}
        }.onFailure{records.clear()}
    }
    private fun key(n:SortedExecution.Node)=digest("layout-v1\n$profile\n${n.id}\n${n.name}\n${n.size}\n${n.modified}")
    fun pending(moves:List<SortedExecution.Move>)=moves.count{key(it.source) !in records}
    fun retryUncertain(moves:List<SortedExecution.Move>) {
        moves.forEach{val k=key(it.source);if(records[k]?.optBoolean("uncertain",true)!=false)records.remove(k)}
        save()
    }
    private fun save() {
        require(directory.isDirectory || directory.mkdirs())
        while(records.size>MAX_RECORDS)records.remove(records.keys.first())
        val temporary=File(directory,file.name+".tmp")
        try {
            val bytes=JSONArray(records.values.toList()).toString().toByteArray();require(bytes.size<=2_000_000)
            java.io.FileOutputStream(temporary).use{it.write(bytes);it.fd.sync()}
            Files.move(temporary.toPath(),file.toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING)
        } finally {temporary.delete()}
    }
    private fun remember(source:SortedExecution.Node,move:SortedExecution.Move?,note:String) {
        records[key(source)]=JSONObject().put("key",key(source)).put("uncertain",move==null || move.name==source.name && PdfNames.unclear(source.name)).put("name",move?.name ?: "").put("folder",move?.folder ?: "").put("hash",move?.evidenceSha256 ?: "").put("note",note.take(240))
        save()
    }
    fun result(base:RepeatSortPlanning.Plan,selected:Set<String>):PdfUnderstanding.Result {
        val moves=mutableListOf<SortedExecution.Move>();val notes=mutableListOf<String>();val destinations=mutableSetOf<String>();var count=0
        for(move in base.moves) {
            var chosen=move
            if(move.source.id in selected) {
                val record=records[key(move.source)]
                if(record==null){if(base.renameOnly)continue}
                else {
                    count++
                    record.optString("note").takeIf{it.isNotBlank()}?.let{if(notes.size<20)notes+=it}
                    val name=record.optString("name");val folder=record.optString("folder");val hash=record.optString("hash")
                    if(name.isNotBlank() && ActionPacks.safeName(name) && hash.matches(Regex("[a-f0-9]{64}")) &&
                        (if(base.renameOnly)folder==move.folder else folder in RepeatSortPlanning.categories))chosen=move.copy(name=name,folder=folder,evidenceSha256=hash)
                    else if(base.renameOnly)continue
                }
            }
            if(base.renameOnly && chosen.name==chosen.source.name)continue
            val parent=chosen.source.id.substringBeforeLast('/')
            val k=(if(base.renameOnly)parent else ActionPacks.folded(chosen.folder))+"/"+ActionPacks.folded(chosen.name)
            val collision=if(base.renameOnly)base.inventory.roots.any{it.id!=chosen.source.id && it.id.substringBeforeLast('/')==parent && ActionPacks.folded(it.name)==ActionPacks.folded(chosen.name)} else {
                val target=base.inventory.sortedChildren.singleOrNull{ActionPacks.folded(it.name)==ActionPacks.folded(chosen.folder)}
                target!=null && (!target.directory || base.inventory.contents[target.id].orEmpty().any{ActionPacks.folded(it.name)==ActionPacks.folded(chosen.name)})
            }
            if(collision || !destinations.add(k)){if(notes.size<20)notes+="${chosen.source.name}: suggested name conflicts; left unchanged."} else moves+=chosen
        }
        return PdfUnderstanding.Result(base.copy(moves=moves),notes,count)
    }
    suspend fun run(base:RepeatSortPlanning.Plan,selected:Set<String>,progress:(Int,Int)->Unit,pauseMs:Long=SorterWorkPolicy.PAUSE_MS,validate:suspend(SortedExecution.Move,String)->Boolean={_,_->true},
        analyse:suspend(SortedExecution.Move)->Pair<SortedExecution.Move?,String>):PdfUnderstanding.Result {
        require(selected.size in 1..MAX_RECORDS && selected.all{id->base.moves.any{it.source.id==id}})
        val candidates=base.moves.filter{it.source.id in selected};var sincePause=0
        for((index,move) in candidates.withIndex()) {
            coroutineContext.ensureActive();progress(index+1,candidates.size)
            val previous=records[key(move.source)]
            if(previous!=null) {
                val hash=previous.optString("hash")
                if(hash.isBlank() || validate(move,hash))continue
                records.remove(key(move.source));save()
            }
            if(sincePause>0)delay(if(sincePause%3==0)pauseMs*5 else pauseMs)
            try {
                val outcome=withTimeoutOrNull(90_000){analyse(move)}
                if(outcome==null)remember(move.source,null,"${move.source.name}: analysis timed out; left unchanged.")
                else remember(move.source,outcome.first,outcome.second)
            }catch(cancelled:CancellationException){throw cancelled}
            catch(_:Exception){remember(move.source,null,"${move.source.name}: could not identify safely; left unchanged.")}
            sincePause++
        }
        return result(base,selected)
    }
}
