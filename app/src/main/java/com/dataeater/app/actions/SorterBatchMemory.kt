package com.dataeater.app.actions

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import org.json.JSONArray
import org.json.JSONObject

/** Private review decisions, not a saved plan, content, consent or execution authority. */
internal class SorterBatchMemory(private val directory:File,scope:String) {
    companion object {
        const val BATCH_SIZE=15
        private fun hash(text:String)=MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString(""){"%02x".format(it)}
        fun identity(node:SortedExecution.Node)=hash("${node.id}\n${node.name}\n${node.size}\n${node.modified}")
        fun chosen(plan:RepeatSortPlanning.Plan,selected:Set<String>):RepeatSortPlanning.Plan {
            require(plan.moves.size<=BATCH_SIZE && selected.all{id->plan.moves.any{it.source.id==id}})
            return plan.copy(moves=plan.moves.filter{it.source.id in selected})
        }
    }
    data class Stats(val reviewed:Int,val total:Int,val changed:Int) {
        val remaining get()=total-reviewed
        fun label()="This session: $reviewed of $total reviewed · $changed changed · $remaining remaining"
    }
    private val file=File(directory,hash(scope)+".json")
    private data class Decision(val state:String,val result:String?=null)
    private var entries=linkedMapOf<String,Decision>()
    init {
        if(file.isFile) {
            require(file.length()<=4_000_000){"Progress record is too large."}
            val array=JSONArray(file.readText());require(array.length()<=20_000)
            for(index in 0 until array.length()){val item=array.getJSONObject(index);val key=item.getString("id");val state=item.getString("state");require(key.matches(Regex("[a-f0-9]{64}")) && state in setOf("pending","changed","kept","uncertain"));val result=item.optString("result").takeIf{it.isNotBlank()};require(result==null || result.matches(Regex("[a-f0-9]{64}")));entries[key]=Decision(state,result)}
        }
    }
    private fun update(edit:(LinkedHashMap<String,Decision>)->Unit) {
        val next=LinkedHashMap(entries);edit(next);require(next.size<=20_000){"Progress record is full. Choose another source folder."}
        require(directory.isDirectory || directory.mkdirs())
        val temporary=File(directory,file.name+".tmp")
        try {
            val data=JSONArray(next.map{(id,state)->JSONObject().put("id",id).put("state",state.state).apply{state.result?.let{put("result",it)}}}).toString().toByteArray();require(data.size<=4_000_000)
            java.io.FileOutputStream(temporary).use{it.write(data);it.fd.sync()}
            Files.move(temporary.toPath(),file.toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING)
            entries=next
        }finally{temporary.delete()}
    }
    fun observe(moves:List<SortedExecution.Move>) {
        val present=moves.map{identity(it.source)}.toSet()
        update{next->next.entries.removeAll{it.value.state=="pending" && it.key !in present};val results=next.values.mapNotNull{it.result}.toSet();present.filter{it !in results}.forEach{next.putIfAbsent(it,Decision("pending"))}}
    }
    fun batch(base:RepeatSortPlanning.Plan):RepeatSortPlanning.Plan = base.copy(moves=base.moves.filter{entries[identity(it.source)]?.state=="pending"}.take(BATCH_SIZE))
    fun record(nodes:List<SortedExecution.Node>,state:String) {
        require(state in setOf("changed","kept","uncertain"))
        update{next->nodes.forEach{node->val key=identity(node);require(key in next);next[key]=Decision(state)}}
    }
    /** Only verified completed writes supply a result identity, preventing the renamed file re-entering this session. */
    fun recordChanged(completed:List<Pair<SortedExecution.Node,SortedExecution.Node?>>) {
        update{next->completed.forEach{(source,result)->
            val key=identity(source);require(key in next)
            next[key]=Decision("changed",result?.let(::identity))
        }}
    }
    fun recordRecovered(source:SortedExecution.Node,result:SortedExecution.Node,restored:Boolean) {
        val key=identity(source);val decision=Decision(if(restored)"kept" else "changed",identity(result))
        if(entries[key]==decision)return
        update { next -> next[key]=decision }
    }
    fun stats()=Stats(entries.count{it.value.state!="pending"},entries.size,entries.count{it.value.state=="changed"})
}
