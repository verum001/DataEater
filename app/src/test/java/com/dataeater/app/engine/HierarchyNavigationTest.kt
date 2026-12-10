package com.dataeater.app.engine

import com.dataeater.app.model.*
import com.dataeater.app.data.*
import org.json.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class HierarchyNavigationTest {
    private fun fixture(): Pair<List<Chunk>, List<SourceInfo>> {
        val chunks = listOf(Chunk("p", "s", "Safety", 1, "Disconnect power before maintenance."),
            Chunk("c", "s", "Pump", 2, "Pump torque 80 Nm."),
            Chunk("p2", "s", "Safety", 1, "Wear eye protection."),
            Chunk("p3", "s", "Safety", 1, "Allow equipment to cool."))
        fun node(id: String, parent: String?, refs: List<String>, status: String = "reviewed") = JSONObject()
            .put("id", id).put("parent_id", parent ?: JSONObject.NULL).put("kind", if(parent==null) "document" else "section")
            .put("title", id).put("page_start",1).put("page_end",2).put("status",status).put("origin","manual").put("passage_ids",JSONArray(refs))
        val tree = JSONObject().put("version",1).put("source_id","s").put("total_pages",2)
            .put("nodes",JSONArray().put(node("root",null,listOf("p","p2","p3"))).put(node("child","root",listOf("c"))))
        return chunks to listOf(SourceInfo("s","Invented","",0,tree.toString()))
    }
    @Test fun appendsOnlyTwoWholeParentsAndFitsWithoutCuttingOriginals() {
        val (chunks,sources)=fixture();val rag=RagEngine(chunks,sources);val found=rag.retrieve("pump torque",1)
        assertEquals(listOf("c","p","p2"),found.map { it.chunk.id })
        val fitted=rag.fitContext(found,150);assertEquals(listOf("c"),fitted.map { it.chunk.id })
        assertEquals(chunks[1].text,fitted.single().chunk.text)
    }
    @Test fun candidatesCannotInheritTrustedAncestors() {
        val (chunks,sources)=fixture();val tree=JSONObject(sources.single().hierarchyJson!!)
        tree.getJSONArray("nodes").getJSONObject(1).put("status","candidate")
        assertEquals(listOf("c"),RagEngine(chunks,listOf(sources.single().copy(hierarchyJson=tree.toString()))).retrieve("pump",1).map { it.chunk.id })
    }
    @Test fun exactCodeConstraintAlsoAppliesToParentsAndNoHitStaysEmpty() {
        val (chunks,sources)=fixture();val changed=chunks.map { if(it.id=="c") it.copy(text="Pump fuse F12.") else it }
        val rag=RagEngine(changed,sources)
        assertEquals(listOf("c"),rag.retrieve("fuse F12",1).map { it.chunk.id })
        assertTrue(rag.retrieve("fuse F13").isEmpty())
    }
    @Test fun oversizedParentIsSkippedWholeAndLegacyKeepsExistingSearch() {
        val (chunks,sources)=fixture();val changed=chunks.map { if(it.id=="p") it.copy(text="x".repeat(2001)) else it }
        assertEquals(listOf("c","p2","p3"),RagEngine(changed,sources).retrieve("pump",1).map { it.chunk.id })
        assertEquals(listOf("c"),RagEngine(chunks,sources.map { it.copy(hierarchyJson=null) }).retrieve("pump",1).map { it.chunk.id })
    }
    @Test fun sharedPythonKotlinVectorsValidateThroughActualRuntimeIndex() {
        val values=JSONObject(javaClass.getResourceAsStream("/hierarchy-vectors.json")!!.bufferedReader().use { it.readText() })
        val chunks=DatabaseReader.parseChunks((0 until values.getJSONArray("chunks").length()).joinToString("\n") { values.getJSONArray("chunks").getJSONObject(it).toString() })
        val cases=values.getJSONArray("cases")
        for(i in 0 until cases.length()) {
            val c=cases.getJSONObject(i);val accepted=try { HierarchyNavigation(listOf(SourceInfo(values.getString("source_id"),"Invented","",0,c.getJSONObject("value").toString())),chunks);true } catch(_: Exception) { false }
            assertEquals(c.getString("name"),c.getBoolean("accepted"),accepted)
        }
    }
    @Test fun actualReaderAndCollectionKeepSourceLocalLinks() {
        val file=File.createTempFile("hierarchy-runtime-", ".dataeater")
        try {
            javaClass.getResourceAsStream("/hierarchy-example.dataeater")!!.use { input -> file.outputStream().use { input.copyTo(it) } }
            val opened=DatabaseReader.openFile(file);assertTrue(opened.sources.any { it.hierarchyJson!=null })
            val collection=DatabaseCollection.combine(listOf(opened,opened.copy(fileName="second.dataeater")))
            val index=HierarchyNavigation(collection.sources,collection.chunks)
            assertTrue(collection.sources.all { source -> source.hierarchyJson==null || JSONObject(source.hierarchyJson).getString("source_id")==source.id })
            val chunks=collection.chunks.filter { it.sourceId=="0:mx" }
            for(c in chunks) {
                val added=index.expand(listOf(SearchEngine.SearchResult(c,1.0,emptyList())),"service").drop(1)
                assertTrue(added.all { it.chunk.sourceId==c.sourceId && it.chunk.id.startsWith("0:") })
            }
        } finally { file.delete() }
    }
    @Test(expected=IllegalArgumentException::class) fun unknownMetadataVersionRejected() {
        val (chunks,sources)=fixture();val tree=JSONObject(sources.single().hierarchyJson!!).put("version",2)
        HierarchyNavigation(listOf(sources.single().copy(hierarchyJson=tree.toString())),chunks)
    }
    @Test fun encryptedSourceMetadataSurvivesActualDecryptAndReaderValidation() {
        val directory=kotlin.io.path.createTempDirectory("hierarchy-encrypted-").toFile()
        try {
            val plain=File(directory,"plain.dataeater")
            javaClass.getResourceAsStream("/hierarchy-example.dataeater")!!.use { input -> plain.outputStream().use { input.copyTo(it) } }
            val signing=com.dataeater.app.builder.BuilderCrypto.createKey();val locked=File(directory,"locked.dataeater")
            val secret=com.dataeater.app.builder.BuilderCrypto.encrypt(plain,locked,"Synthetic","",signing.getString("public_key"))
            val key=com.dataeater.app.builder.BuilderCrypto.secretKey(secret)
            val opened=try { DatabaseReader.openLocked(locked,key) } finally { key.fill(0) }
            assertEquals(listOf("mx3","mx2","mx1"),RagEngine(opened.chunks,opened.sources).retrieve("cover bolts",1).map { it.chunk.id })
        } finally { directory.deleteRecursively() }
    }

}
