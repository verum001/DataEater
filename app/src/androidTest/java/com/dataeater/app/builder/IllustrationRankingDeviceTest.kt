package com.dataeater.app.builder

import androidx.test.platform.app.InstrumentationRegistry
import com.dataeater.app.data.DatabaseReader
import com.dataeater.app.engine.RagEngine
import com.dataeater.app.engine.SearchEngine
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/** Opt-in comparison of search results and the first diagram retained in chat. */
class IllustrationRankingDeviceTest {
    @Test fun rankExistingPack() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.containsKey("rankingJob"))
        val instrument = InstrumentationRegistry.getInstrumentation()
        require(instrument.targetContext.packageName == "com.dataeater.app")
        val job = requireNotNull(args.getString("rankingJob"))
        require(Regex("ranking-[a-f0-9]{12}").matches(job))
        val root = File("/sdcard/Download", job)
        val pack = File(root, "reviewed.dataeater")
        require(BuilderReview.fingerprint(pack) == args.getString("packHash"))
        val opened = DatabaseReader.openFile(pack)
        val engine = SearchEngine(opened.chunks)
        val rag = RagEngine(opened.chunks, opened.sources)
        val results = JSONArray()
        val queries = File(root, "queries.tsv")
        require(BuilderReview.fingerprint(queries) == args.getString("queriesHash"))
        for (line in queries.readLines()) {
            val (target, query) = line.split('\t', limit = 2)
            val hits = engine.search(query, 1)
            val retained = rag.fitContext(rag.retrieve(query, 4), 4000)
            val diagrams = rag.diagrams(retained)
            results.put(JSONObject().put("target", target.toInt()).put("query", query)
                .put("search", hits.firstOrNull()?.chunk?.page ?: 0)
                .put("chat", diagrams.firstOrNull()?.page ?: 0))
        }
        instrument.sendStatus(2, android.os.Bundle().apply { putString("ranking", results.toString()) })
        assertTrue(results.length() > 0)
        for (i in 0 until results.length()) {
            val row = results.getJSONObject(i)
            assertEquals(row.getString("query"), row.getInt("target"), row.getInt("search"))
            assertEquals(row.getString("query"), row.getInt("target"), row.getInt("chat"))
        }
    }
}
