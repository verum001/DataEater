package com.dataeater.app.builder

import com.dataeater.app.data.DatabaseReader
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Base64

class IllustratedPreparationTest {
    @get:Rule val temp = TemporaryFolder()
    private fun cases() = JSONObject(javaClass.getResourceAsStream("/illustrated-interop.json")!!.bufferedReader().use { it.readText() }).getJSONArray("cases")
    @Test fun pythonPreparationVectorsMatchAndroidValidation() {
        val cases = cases()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i); val input = temp.newFile(c.getString("name") + ".zip")
            input.writeBytes(Base64.getDecoder().decode(c.getString("zip")))
            val out = File(temp.root, c.getString("name") + ".dataeater")
            if (c.getBoolean("accepted")) {
                IllustratedPreparation.build(input, out)
                val opened = DatabaseReader.openFile(out)
                assertEquals("c", opened.chunks.single().id)
                assertEquals(listOf("Testing", "Control"), opened.chunks.single().sourcePage!!.sectionPath)
                assertTrue(opened.chunks.single().diagrams.single().description.contains("Synthetic"))
            } else {
                try { IllustratedPreparation.build(input, out); fail(c.getString("name")) } catch (_: Exception) {}
                assertFalse(c.getString("name"), out.exists())
            }
        }
        assertTrue(temp.root.listFiles()!!.none { it.name.startsWith(".illustrated-") })
    }
    @Test fun existingOutputIsNeverChanged() {
        val c = cases().getJSONObject(0); val input = temp.newFile("input.zip").apply { writeBytes(Base64.getDecoder().decode(c.getString("zip"))) }
        val out = temp.newFile("existing.dataeater").apply { writeText("keep") }
        try { IllustratedPreparation.build(input, out); fail("Existing output accepted") } catch (_: IllegalArgumentException) {}
        assertEquals("keep", out.readText())
    }
    @Test fun aiReturnIsDetectedButStillRequiresCompleteIllustratedValidation() {
        val input = temp.newFile("ai-return.zip").apply { writeBytes(Base64.getDecoder().decode(cases().getJSONObject(0).getString("zip"))) }
        assertTrue(BuilderReview.isIllustrated(input))
        val fake = temp.newFile("fake.zip")
        BuilderCore.writeZip(fake, linkedMapOf("preparation.json" to "{}".toByteArray()))
        assertTrue(BuilderReview.isIllustrated(fake))
        val output = File(temp.root, "fake.dataeater")
        try { IllustratedPreparation.build(fake, output); fail("Incomplete AI result accepted") } catch (_: Exception) {}
        assertFalse(output.exists())
        val legacy = temp.newFile("legacy.zip")
        BuilderCore.writeZip(legacy, linkedMapOf("review.json" to "{}".toByteArray()))
        assertFalse(BuilderReview.isIllustrated(legacy))
    }
    @Test fun interruptedBuildDoesNotPublishOrLeaveStages() {
        val c = cases().getJSONObject(0); val input = temp.newFile("input.zip").apply { writeBytes(Base64.getDecoder().decode(c.getString("zip"))) }
        val out = File(temp.root, "cancelled.dataeater")
        Thread.currentThread().interrupt()
        try { IllustratedPreparation.build(input, out); fail("Cancelled build published") } catch (_: InterruptedException) {}
        finally { Thread.interrupted() }
        assertFalse(out.exists()); assertTrue(temp.root.listFiles()!!.none { it.name.startsWith(".illustrated-") })
    }
    private fun hierarchyPreparation(total: Int): File {
        val input=temp.newFile("hierarchy-$total.zip")
        val data=linkedMapOf<String,ByteArray>()
        java.util.zip.ZipInputStream(Base64.getDecoder().decode(cases().getJSONObject(0).getString("zip")).inputStream()).use { z ->
            while(true) { val entry=z.nextEntry ?: break;data[entry.name]=z.readBytes() }
        }
        val recipe=JSONObject(data.getValue("recipe.json").toString(Charsets.UTF_8))
        val node=JSONObject().put("id","root").put("parent_id",JSONObject.NULL).put("kind","document").put("title","Invented")
            .put("page_start",1).put("page_end",total).put("status","reviewed").put("origin","manual").put("passage_ids",org.json.JSONArray().put("c"))
        recipe.getJSONArray("sources").getJSONObject(0).put("hierarchy",JSONObject().put("version",1).put("source_id","s").put("total_pages",total).put("nodes",org.json.JSONArray().put(node)))
        recipe.getJSONArray("chunks").getJSONObject(0).put("page_end",1)
        data["recipe.json"]=recipe.toString().toByteArray()
        val header=JSONObject(data.getValue("preparation.json").toString(Charsets.UTF_8))
        header.getJSONObject("files").put("recipe.json",JSONObject().put("bytes",data.getValue("recipe.json").size)
            .put("sha256","sha256:"+BuilderCore.sha(data.getValue("recipe.json"))))
        data["preparation.json"]=header.toString().toByteArray()
        java.util.zip.ZipOutputStream(input.outputStream()).use { zip ->
            for((name,bytes) in data) { zip.putNextEntry(java.util.zip.ZipEntry(name));zip.write(bytes);zip.closeEntry() }
        }
        return input
    }
    @Test fun checkedIllustratedHierarchySurvivesCreationAndReader() {
        val out=File(temp.root,"hierarchy.dataeater");IllustratedPreparation.build(hierarchyPreparation(1),out)
        val opened=DatabaseReader.openFile(out)
        assertEquals(1,JSONObject(opened.sources.single().hierarchyJson!!).getInt("total_pages"))
        assertEquals(1,opened.chunks.single().pageEnd);assertTrue(opened.chunks.single().diagrams.isNotEmpty())
    }
    @Test fun illustratedHierarchyCannotClaimDifferentOriginalPageCount() {
        val out=File(temp.root,"mismatch.dataeater")
        try { IllustratedPreparation.build(hierarchyPreparation(2),out);fail("Wrong source page count accepted") } catch(_: IllegalArgumentException) {}
        assertFalse(out.exists())
    }

}
