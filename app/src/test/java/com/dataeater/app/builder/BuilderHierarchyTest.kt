package com.dataeater.app.builder

import com.dataeater.app.data.DatabaseReader
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class BuilderHierarchyTest {
    private fun vectors() = JSONObject(javaClass.getResourceAsStream("/hierarchy-vectors.json")!!.bufferedReader().use { it.readText() })
    @Test fun pythonKotlinValidationParity() {
        val v = vectors();val cases = v.getJSONArray("cases")
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            val accepted = try { BuilderHierarchy.validate(c.getJSONObject("value"), v.getString("source_id"), v.getJSONArray("chunks"));true } catch (_: Exception) { false }
            assertEquals(c.getString("name"), c.getBoolean("accepted"), accepted)
        }
        assertEquals(17, cases.length())
    }
    @Test fun emitterMatchesPythonWithoutChangingPassages() {
        val v = vectors();val chunks = v.getJSONArray("chunks");val original = chunks.toString()
        val result = BuilderHierarchy.fromPassages("mx", "Invented MX workshop manual", 7, chunks, "bookmark")
        fun canonical(value: Any?): String = when (value) {
            is JSONObject -> value.keys().asSequence().toList().sorted().joinToString(prefix="{", postfix="}") { JSONObject.quote(it) + ":" + canonical(value.get(it)) }
            is org.json.JSONArray -> (0 until value.length()).joinToString(prefix="[", postfix="]") { canonical(value.get(it)) }
            else -> value.toString()
        }
        assertEquals(canonical(v.getJSONObject("expected_emitter")), canonical(result));assertEquals(original, chunks.toString())
    }
    @Test fun legacyReaderOpensNewOptionalMetadata() {
        val file = File.createTempFile("hierarchy-legacy-", ".dataeater")
        try {
            javaClass.getResourceAsStream("/hierarchy-example.dataeater")!!.use { input -> file.outputStream().use { input.copyTo(it) } }
            val opened = DatabaseReader.openFile(file)
            assertEquals(11, opened.chunks.size);assertEquals(2, opened.sources.size)
            assertEquals(3, opened.chunks.first { it.id == "mx3" }.page)
            assertTrue(opened.chunks.first { it.id == "mx3" }.text.contains("80 Nm"))
        } finally { file.delete() }
    }
    @Test fun builderWritesOptionalTreeAndOldReaderKeepsFacts() {
        val file = File.createTempFile("hierarchy-builder-", ".dataeater")
        try {
            val doc = BuilderCore.Document("Invented", "invented.pdf", "a".repeat(64), 2, 0,
                listOf(BuilderCore.Page(1, "SERVICE\n" + "Disconnect power before service. ".repeat(10), paths = mapOf("SERVICE" to "SERVICE")),
                    BuilderCore.Page(2, "TEST\n" + "Inspect the invented fixture. ".repeat(10), paths = mapOf("TEST" to "SERVICE > TEST"), context = "SERVICE")), hierarchyOrigin = "bookmark")
            BuilderCore.writeDatabase(listOf(doc), BuilderCore.Options("Invented"), file)
            val opened = DatabaseReader.openFile(file);assertTrue(opened.chunks.any { it.text.contains("Disconnect power") })
            java.util.zip.ZipFile(file).use { zip ->
                val sources = org.json.JSONArray(zip.getInputStream(zip.getEntry("sources.json")).bufferedReader().readText())
                assertEquals(1, sources.getJSONObject(0).getJSONObject("hierarchy").getInt("version"))
            }
        } finally { file.delete() }
    }
    @Test fun excessiveInferredDepthKeepsTextAndRecordsOmission() {
        val file = File.createTempFile("hierarchy-depth-", ".dataeater")
        try {
            val text = "Original source text. ".repeat(12)
            val doc = BuilderCore.Document("Deep", "deep.pdf", "b".repeat(64), 1, 0,
                listOf(BuilderCore.Page(1, text, context = (1..12).joinToString(" > ") { "Level $it" })), hierarchyOrigin = "bookmark")
            BuilderCore.writeDatabase(listOf(doc), BuilderCore.Options("Deep"), file)
            assertTrue(DatabaseReader.openFile(file).chunks.any { it.text == text.trim() })
            java.util.zip.ZipFile(file).use { zip ->
                val source = org.json.JSONArray(zip.getInputStream(zip.getEntry("sources.json")).bufferedReader().readText()).getJSONObject(0)
                assertFalse(source.has("hierarchy"));assertEquals("omitted", source.getJSONObject("preparation_quality").getJSONObject("hierarchy_review").getString("status"))
            }
        } finally { file.delete() }
    }
}
