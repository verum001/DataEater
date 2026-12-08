package com.dataeater.app.engine.experimental

import com.dataeater.app.engine.SearchEngine
import com.dataeater.app.model.Chunk
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** Opt-in executable benchmark. Ground truth stays here, never in the retriever/provider. */
class RetrievalBenchmarkTest {
    private fun array(file:File)=JSONArray(file.readText())
    @Test fun benchmark() {
        val root=System.getenv("DATAEATER_RETRIEVAL_BENCHMARK")
        val models=System.getenv("DATAEATER_EMBEDDING_MODELS")
        val report=System.getenv("DATAEATER_RETRIEVAL_REPORT")
        assumeTrue(root!=null && models!=null && report!=null)
        val directory=File(root!!)
        val lock=JSONObject(File(requireNotNull(requireNotNull(directory.parentFile).parentFile),"tools/retrieval/models.lock.json").readText())
        val corpus=array(File(directory,"corpus.json"))
        val questions=array(File(directory,"questions.json"))
        val chunks=(0 until corpus.length()).map { corpus.getJSONObject(it) }.groupBy { it.getString("language") }.mapValues { (_, rows) ->
            rows.map { Chunk(it.getString("id"),it.getString("source_id"),it.getString("section"),it.getInt("page"),it.getString("text")) }
        }
        val lexical=chunks.mapValues { SearchEngine(it.value) }
        val results=JSONArray();val costs=JSONArray()
        for (name in listOf("minilm","distiluse")) {
            val load=System.nanoTime()
            OnnxLocalEmbedder(File(models!!,name),lock.getJSONObject(name).getString("bundleSha256")).use { embedder ->
                costs.put(JSONObject().put("model",name).put("load_ms",(System.nanoTime()-load)/1e6).put("identity",embedder.identity))
                val hybrid=chunks.mapValues { HybridSearchEngine(it.value,embedder) }
                // Index separately; query construction contains no reference answers.
                hybrid.forEach { (lang,engine) ->
                    engine.search(if(lang=="en") "electrical power" else "электричество")
                    costs.put(JSONObject().put("model",name).put("corpus",lang).put("index_ms",engine.statistics.buildNanos/1e6)
                        .put("state",engine.statistics.state).put("vector_bytes",engine.statistics.vectorBytes)
                        .put("heap_used_bytes",Runtime.getRuntime().totalMemory()-Runtime.getRuntime().freeMemory())
                        .put("host_status",File("/proc/self/status").readLines().filter { it.startsWith("VmRSS:")||it.startsWith("VmHWM:") }.joinToString(";")))
                    assertEquals("built",engine.statistics.state)
                }
                // Fixed warm-up, no tuning.
                repeat(3) { hybrid.getValue("en").search("electrical power");hybrid.getValue("ru").search("электричество") }
                for(i in 0 until questions.length()) {
                    val question=questions.getJSONObject(i);val scope=question.getString("scope")
                    val language=if(scope=="ru") "ru" else "en";val query=question.getString("query")
                    var sparse=emptyList<String>();var dense=emptyList<String>()
                    val sparseTimes=mutableListOf<Double>();val hybridTimes=mutableListOf<Double>()
                    repeat(3) { repeat ->
                        // Alternate measured arm order to avoid a fixed second-arm advantage.
                        fun runSparse() { val start=System.nanoTime();sparse=lexical.getValue(language).search(query,10).map { it.chunk.id };sparseTimes+=(System.nanoTime()-start)/1e6 }
                        fun runHybrid() { val start=System.nanoTime();dense=hybrid.getValue(language).search(query,10).map { it.chunk.id };hybridTimes+=(System.nanoTime()-start)/1e6 }
                        if((i+repeat)%2==0){runSparse();runHybrid()}else{runHybrid();runSparse()}
                    }
                    results.put(JSONObject().put("model",name).put("id",question.getString("id")).put("lexical",JSONArray(sparse))
                        .put("hybrid",JSONArray(dense)).put("lexical_ms",JSONArray(sparseTimes)).put("hybrid_ms",JSONArray(hybridTimes)))
                }
            }
        }
        val output=JSONObject().put("schema",1).put("java",System.getProperty("java.version")).put("os",System.getProperty("os.name"))
            .put("arch",System.getProperty("os.arch")).put("processors",Runtime.getRuntime().availableProcessors())
            .put("costs",costs).put("results",results)
        File(report!!).writeText(output.toString(2)+"\n")
        assertEquals(questions.length()*2,results.length())
    }
}
