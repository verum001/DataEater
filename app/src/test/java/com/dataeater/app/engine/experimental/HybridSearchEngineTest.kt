package com.dataeater.app.engine.experimental

import com.dataeater.app.engine.SearchEngine
import com.dataeater.app.model.Chunk
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

class HybridSearchEngineTest {
    private val chunks = listOf(Chunk("a", "s", "Fuel", 7, "fuel pump"), Chunk("b", "s", "Cooling", 8, "water radiator"))
    private class Embedding : HybridSearchEngine.LocalEmbedder {
        override val identity = "a".repeat(64)
        override val dimensions = 2
        var calls = 0
        override fun embed(text: String): FloatArray { calls++; return if (text == "water radiator") floatArrayOf(0f,1f) else floatArrayOf(1f,0f) }
    }
    @Test fun `semantic candidate retains exact source object and default lexical is unchanged`() {
        assertTrue(SearchEngine(chunks).search("бензонасос").isEmpty())
        val result = HybridSearchEngine(chunks, Embedding()).search("бензонасос")
        assertSame(chunks[0], result.first().chunk)
        assertEquals(7, result.first().chunk.page)
        assertNull(result.first().lexicalRank)
    }
    @Test fun `index is lazy and reused`() {
        val e = Embedding(); val h = HybridSearchEngine(chunks, e)
        assertEquals(0, e.calls); h.search("fuel"); assertEquals(3,e.calls)
        h.search("fuel"); assertEquals(4,e.calls)
    }
    @Test fun `oversized corpus falls back without embedding a partial index`() {
        val e = Embedding();val h = HybridSearchEngine(chunks,e,maxChunks=1)
        assertEquals(SearchEngine(chunks).search("fuel").map { it.chunk },h.search("fuel").map { it.chunk })
        assertEquals("over-budget",h.statistics.state);assertEquals(0,e.calls)
    }
    @Test fun `protected default writes no derived data`() {
        val dir=Files.createTempDirectory("no-disk").toFile()
        try { HybridSearchEngine(chunks,Embedding(),dir).search("fuel");assertEquals(0,dir.listFiles()!!.size) }
        finally { dir.deleteRecursively() }
    }
    @Test fun `checked disk cache reuses vectors and corrupted cache rebuilds`() {
        val dir=Files.createTempDirectory("vectors").toFile()
        try {
            HybridSearchEngine(chunks,Embedding(),dir,true).search("fuel")
            val e=Embedding();val h=HybridSearchEngine(chunks,e,dir,true);h.search("fuel")
            assertEquals("cache",h.statistics.state);assertEquals(1,e.calls)
            val file=dir.listFiles()!!.single();val bytes=file.readBytes();bytes[80]=(bytes[80].toInt() xor 1).toByte();file.writeBytes(bytes)
            val e2=Embedding();val rebuilt=HybridSearchEngine(chunks,e2,dir,true);rebuilt.search("fuel")
            assertEquals("built",rebuilt.statistics.state);assertEquals(3,e2.calls)
        } finally { dir.deleteRecursively() }
    }
    @Test fun `identity binds source content order citation and model`() {
        val key=HybridSearchEngine.fingerprint(chunks,"a")
        listOf(chunks.reversed(),listOf(chunks[0].copy(text="fuel valve"),chunks[1]),
            listOf(chunks[0].copy(page=9),chunks[1]),listOf(chunks[0].copy(sourceId="different"),chunks[1])).forEach {
            assertNotEquals(key,HybridSearchEngine.fingerprint(it,"a"))
        }
        assertNotEquals(key,HybridSearchEngine.fingerprint(chunks,"b"))
    }
    @Test fun `bad embeddings cannot enter cache or replace lexical fallback`() {
        val e=object:HybridSearchEngine.LocalEmbedder {
            override val identity="b".repeat(64);override val dimensions=2
            override fun embed(text:String)=floatArrayOf(Float.NaN,0f)
        }
        val h=HybridSearchEngine(chunks,e)
        assertEquals(SearchEngine(chunks).search("fuel").map { it.chunk },h.search("fuel").map { it.chunk })
        assertEquals("unavailable",h.statistics.state)
    }
    @Test fun `cancellation publishes neither partial vectors nor cache`() {
        val dir=Files.createTempDirectory("cancel").toFile();var checks=0
        try {
            val h=HybridSearchEngine(chunks,Embedding(),dir,true,cancelled={++checks>2})
            try { h.search("fuel");fail("cancelled") } catch (_:InterruptedException) { }
            assertEquals(0,dir.listFiles()!!.size);assertEquals("not-built",h.statistics.state)
        } finally { dir.deleteRecursively() }
    }
    @Test fun `ambiguous corpus and invalid limits rejected`() {
        try { HybridSearchEngine(chunks+chunks[0],Embedding());fail("duplicate") } catch (_:IllegalArgumentException) { }
        try { HybridSearchEngine(chunks,Embedding(),maxVectorBytes=0);fail("invalid limit") } catch (_:IllegalArgumentException) { }
    }
    @Test fun `query limit and blank input do not invoke model`() {
        val e=Embedding();val h=HybridSearchEngine(chunks,e)
        assertTrue(h.search(" ").isEmpty());assertTrue(h.search("fuel",0).isEmpty());assertEquals(0,e.calls)
    }
    @Test fun `overlong passages fall back without partial semantic work`() {
        val e=Embedding();val h=HybridSearchEngine(listOf(chunks[0].copy(text="fuel ".repeat(4000))),e)
        assertTrue(h.search("fuel").isNotEmpty());assertEquals("over-budget",h.statistics.state);assertEquals(0,e.calls)
    }
    @Test fun `cache quota and foreign files are respected`() {
        val dir=Files.createTempDirectory("quota").toFile()
        try {
            val foreign=java.io.File(dir,"notes.txt");foreign.writeText("keep")
            repeat(12) { n -> HybridSearchEngine(listOf(chunks[0].copy(page=n)),Embedding(),dir,true,maxVectorBytes=8).search("fuel") }
            assertEquals("keep",foreign.readText())
            assertTrue(dir.listFiles()!!.filter { it.extension=="vectors" }.sumOf { it.length() }<=8*2+448)
            assertFalse(dir.listFiles()!!.any { it.extension=="tmp" })
        } finally { dir.deleteRecursively() }
    }
    @Test fun `cache symlinks are not read or followed`() {
        val parent=Files.createTempDirectory("links").toFile();val real=java.io.File(parent,"real").also { it.mkdir() }
        try {
            val link=java.io.File(parent,"link");Files.createSymbolicLink(link.toPath(),real.toPath())
            val h=HybridSearchEngine(chunks,Embedding(),link,true);h.search("fuel")
            assertEquals("built",h.statistics.state);assertEquals(0,real.listFiles()!!.size)
        } finally { parent.deleteRecursively() }
    }
    @Test fun `existing integrity checked v1 pack and RAG citations remain compatible`() {
        val file=java.io.File("../dataeater/databases/demo.dataeater");val original=file.readBytes()
        val pack=com.dataeater.app.data.DatabaseReader.openFile(file)
        val hits=HybridSearchEngine(pack.chunks,Embedding()).search("fuel pump")
        assertTrue(hits.isNotEmpty());assertTrue(hits.all { hit -> pack.chunks.any { it===hit.chunk } })
        val rag=com.dataeater.app.engine.RagEngine(pack.chunks,pack.sources)
        val references=rag.retrieve("fuel pump");assertTrue(references.isNotEmpty())
        assertTrue(references.all { item -> item.citation.contains(item.chunk.section) && item.citation.endsWith("page ${item.chunk.page}") })
        assertArrayEquals(original,file.readBytes())
    }
    @Test fun `concurrent cache writers respect the total disk budget`() {
        val dir=Files.createTempDirectory("concurrent-cache").toFile()
        val executor=java.util.concurrent.Executors.newFixedThreadPool(4)
        try {
            val rows=List(100) { floatArrayOf(1f,0f) }
            val jobs=(0..11).map { n -> executor.submit { VectorCache(dir,800).write(n.toString(16).padStart(64,'0'),rows,2) } }
            jobs.forEach { it.get(10,java.util.concurrent.TimeUnit.SECONDS) }
            assertTrue(dir.listFiles()!!.sumOf { it.length() }<=800*2+448)
        } finally { executor.shutdownNow();dir.deleteRecursively() }
    }
}
