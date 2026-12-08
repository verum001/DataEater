package com.dataeater.app.engine.experimental

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class OnnxParityTest {
    @Test fun `official tokenizers and Python ORT agree with Kotlin inputs and vectors`() {
        val root=System.getenv("DATAEATER_RETRIEVAL_BENCHMARK");val models=System.getenv("DATAEATER_EMBEDDING_MODELS")
        assumeTrue(root!=null && models!=null)
        val dir=File(root!!);val lock=JSONObject(File(requireNotNull(requireNotNull(dir.parentFile).parentFile),"tools/retrieval/models.lock.json").readText())
        val rows=JSONArray(File(dir,"parity.json").readText())
        for(name in listOf("minilm","distiluse")) {
            val model=File(models!!,name);val config=JSONObject(File(model,"embedding.json").readText())
            val tokenizer=WordPiece(File(model,"vocab.txt").readLines(),config.getBoolean("lowercase"))
            OnnxLocalEmbedder(model,lock.getJSONObject(name).getString("bundleSha256")).use { engine ->
                for(i in 0 until rows.length()) {
                    val row=rows.getJSONObject(i);if(row.getString("model")!=name)continue
                    val text=row.getString("text");val tokens=row.getJSONArray("tokens")
                    assertEquals("$name token IDs case $i",(0 until tokens.length()).map { tokens.getLong(it) },tokenizer.tokens(text))
                    val expected=row.getJSONArray("vector");val actual=engine.embed(text)
                    assertEquals(expected.length(),actual.size)
                    actual.forEachIndexed { j, v -> assertEquals("$name vector case $i/$j",expected.getDouble(j),v.toDouble(),0.0001) }
                }
            }
        }
    }
}
