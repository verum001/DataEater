package com.dataeater.app.engine.experimental

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.Debug
import androidx.test.platform.app.InstrumentationRegistry
import com.dataeater.app.engine.SearchEngine
import com.dataeater.app.model.Chunk
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** Opt-in isolated research-package test; never reads owner packs/chats or changes power settings. */
class RetrievalDeviceTest {
    private fun snapshot(context:Context):JSONObject {
        val battery=context.registerReceiver(null,IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val memory=ActivityManager.MemoryInfo();(context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(memory)
        return JSONObject().put("pss_kib_sample",Debug.getPss()).put("native_heap_bytes",Debug.getNativeHeapAllocatedSize())
            .put("available_device_bytes",memory.availMem)
            .put("battery_temperature_tenths_c",battery?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE,-1))
            .put("plugged",battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED,-1))
            .put("charge_counter_uah",(context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager).getIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER))
    }
    @Test fun frozenRetrievalComparison() {
        val instrumentation=InstrumentationRegistry.getInstrumentation();val context=instrumentation.targetContext
        val args=InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("runRetrievalStage1")=="true")
        assertTrue("Only isolated research application",context.packageName.endsWith(".research"))
        val root=File(context.filesDir,"retrieval-stage1")
        val name=args.getString("embeddingModel")?:"distiluse";require(name in listOf("minilm","distiluse"))
        val corpus=JSONArray(File(root,"corpus.json").readText());val questions=JSONArray(File(root,"questions.json").readText())
        val lock=JSONObject(File(root,"models.lock.json").readText())
        val chunks=(0 until corpus.length()).map { corpus.getJSONObject(it) }.groupBy { it.getString("language") }.mapValues { (_, rows) ->
            rows.map { Chunk(it.getString("id"),it.getString("source_id"),it.getString("section"),it.getInt("page"),it.getString("text")) }
        }
        val before=snapshot(context);val costs=JSONArray();val results=JSONArray();val loaded=System.nanoTime()
        OnnxLocalEmbedder(File(root,"models/$name"),lock.getJSONObject(name).getString("bundleSha256")).use { provider ->
            costs.put(JSONObject().put("model",name).put("load_ms",(System.nanoTime()-loaded)/1e6).put("after_load",snapshot(context)))
            val lexical=chunks.mapValues { SearchEngine(it.value) };val hybrid=chunks.mapValues { HybridSearchEngine(it.value,provider) }
            hybrid.forEach { (lang,engine) ->
                engine.search(if(lang=="en") "electrical power" else "электричество")
                assertEquals("built",engine.statistics.state)
                costs.put(JSONObject().put("model",name).put("corpus",lang).put("index_ms",engine.statistics.buildNanos/1e6)
                    .put("vector_bytes",engine.statistics.vectorBytes).put("after_index",snapshot(context)))
            }
            for(i in 0 until questions.length()) {
                val question=questions.getJSONObject(i);val scope=question.getString("scope");val lang=if(scope=="ru") "ru" else "en"
                val query=question.getString("query");var sparse=emptyList<String>();var dense=emptyList<String>()
                val st=mutableListOf<Double>();val ht=mutableListOf<Double>()
                repeat(3) { n ->
                    fun s() { val t=System.nanoTime();sparse=lexical.getValue(lang).search(query,10).map { it.chunk.id };st+=(System.nanoTime()-t)/1e6 }
                    fun h() { val t=System.nanoTime();dense=hybrid.getValue(lang).search(query,10).map { it.chunk.id };ht+=(System.nanoTime()-t)/1e6 }
                    if((i+n)%2==0){s();h()}else{h();s()}
                }
                results.put(JSONObject().put("model",name).put("id",question.getString("id")).put("lexical",JSONArray(sparse))
                    .put("hybrid",JSONArray(dense)).put("lexical_ms",JSONArray(st)).put("hybrid_ms",JSONArray(ht)))
            }
        }
        File(root,"device-$name.json").writeText(JSONObject().put("schema",1).put("phone",Build.MANUFACTURER+" "+Build.MODEL)
            .put("sdk",Build.VERSION.SDK_INT).put("abis",JSONArray(Build.SUPPORTED_ABIS.toList())).put("before",before)
            .put("after",snapshot(context)).put("costs",costs).put("results",results)
            .put("limitations","PSS snapshots are not peak memory. Plugged charge-counter changes do not measure energy. No power settings were changed.").toString(2))
    }
}
