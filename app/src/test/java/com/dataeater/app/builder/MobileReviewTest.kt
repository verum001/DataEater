package com.dataeater.app.builder

import com.dataeater.app.data.DatabaseReader
import com.dataeater.app.data.IllustratedPacks
import com.dataeater.app.engine.SearchEngine
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import java.util.zip.ZipFile
import javax.imageio.ImageIO

class MobileReviewTest {
    @get:Rule val temp = TemporaryFolder()
    private val source = "synthetic PDF fixture".toByteArray()
    private val pages = listOf(BuilderCore.Page(1, "The blue box contains six cards."),
        BuilderCore.Page(2, "The red box contains seven cards."))
    private val doc = BuilderCore.Document("Cartons", "boxes.pdf", BuilderCore.sha(source), 2, 0, pages)
    private fun png(page: Int): ByteArray {
        val image = BufferedImage(20, 20, BufferedImage.TYPE_INT_RGB)
        image.setRGB(1, 1, page * 1234)
        return ByteArrayOutputStream().apply { ImageIO.write(image, "png", this) }.toByteArray()
    }

    private fun export(doc: BuilderCore.Document = this.doc, render: (Int) -> ByteArray = ::png): File {
        val workspace = temp.newFolder(UUID.randomUUID().toString())
        val review = File(workspace, "review")
        BuilderReview.export(listOf(doc), review, 30000, "Read template.json")
        val manifest = File(review, "review.json")
        val json = JSONObject(manifest.readText())
        json.getJSONArray("documents").getJSONObject(0).put("original_file", "source-1.pdf")
        manifest.writeText(json.toString())
        File(review, "sources").mkdir()
        File(review, "sources/source-1.pdf").writeBytes(source)
        MobileReview.prepare(workspace, "My boxes", render, "Inspect all pages.")
        return workspace
    }

    private fun complete(template: String): JSONObject {
        val result = JSONObject(template)
        for (i in 0 until result.getJSONArray("pages").length()) result.getJSONArray("pages").getJSONObject(i)
            .put("inspected", true).put("section_path", JSONArray(listOf("Packing", "Box ${i+1}")))
            .put("description", if (i == 0) "Blue carton" else "Red carton with a starwheel")
            .put("search_terms", JSONArray(listOf(if (i == 0) "sapphire" else "crimson")))
            .put("uncertainty", if (i == 0) "" else "Unclear legend")
        return result
    }

    @Test fun oneReplyKeepsFiveHundredPagesAndSparseImageNumbers() {
        val manual = doc.copy(totalPages = 500, pages = (1..500).map {
            BuilderCore.Page(it, if (it == 497) "Wiring diagram of sample device" else "Ordinary notes for unit $it.")
        })
        val workspace = export(manual)
        val selected = ManualSheets.choose(manual)
        assertEquals(listOf(496, 497, 498), selected.map { it.number })
        assertEquals(500, ManualSheets.choose(manual, allPages = true).size)
        assertTrue(selected.any { it.number == 497 })
        val request = File(workspace, "single.zip")
        ManualSheets.zip(File(workspace, "review"), request, selected)
        val reply = ZipFile(request).use { zip ->
            assertEquals(selected.size + 3, zip.size())
            assertNull(zip.getEntry("sources/source-1.pdf"))
            assertNotNull(zip.getEntry("media/page-497.png"))
            complete(zip.getInputStream(zip.getEntry("template.json")).bufferedReader().use { it.readText() })
        }
        val prep = File(workspace, "prepared.zip")
        val bad = JSONObject(reply.toString())
        bad.getJSONArray("pages").getJSONObject(0).put("page", 497)
        assertThrows(IllegalArgumentException::class.java) { MobileReview.assemble(bad, temp.root, prep) }
        MobileReview.assemble(reply, temp.root, prep)
        val pack = File(workspace, "manual.dataeater")
        IllustratedPreparation.build(prep, pack)
        val db = DatabaseReader.openFile(pack)
        assertEquals(manual.pages.map { it.text }, db.chunks.map { it.text })
        assertEquals(selected.map { it.number }, db.chunks.filter { it.diagrams.isNotEmpty() }.map { it.page })
        assertArrayEquals(png(497), IllustratedPacks.image(pack, db.chunks.single { it.page == 497 }.diagrams.single(), true))
    }

    @Test fun largeManualStreamsMoreThanTheOldEntireArchiveBudget() {
        val manual = doc.copy(totalPages = 3000, pages = (1..3000).map {
            BuilderCore.Page(it, if (it in 1001..1800) "Circuit diagram sheet $it" else "Ordinary notes for unit $it.")
        })
        val image = BufferedImage(250, 250, BufferedImage.TYPE_INT_RGB)
        val random = java.util.Random(27)
        for (x in 0 until 250) for (y in 0 until 250) image.setRGB(x, y, random.nextInt())
        val bytes = ByteArrayOutputStream().apply { ImageIO.write(image, "png", this) }.toByteArray()
        val workspace = export(manual) { bytes }
        val selected = ManualSheets.choose(manual)
        assertEquals((1000..1801).toList(), selected.map { it.number })
        val reply = complete(File(workspace, "review/template.json").readText())
        val returned = File(workspace, "answer.zip")
        BuilderCore.writeZip(returned, mapOf("reply.json" to reply.toString(2).toByteArray()))
        val prep = File(workspace, "prepare.zip")
        val outcome = MobileReview.assemble(MobileReview.readReply(returned)!!, temp.root, prep)
        assertEquals(selected.size, outcome.count)
        val pack = File(workspace, "manual.dataeater")
        IllustratedPreparation.build(prep, pack)
        assertTrue(pack.length() > 128L * 1024 * 1024)
        println("streamed pages=3000 bytes=${pack.length()} heap=${Runtime.getRuntime().maxMemory()}")
        val db = DatabaseReader.openFile(pack)
        assertEquals(3000, db.chunks.size)
        assertEquals(802, db.chunks.count { it.diagrams.isNotEmpty() })
        assertEquals(2, DatabaseReader.readManifestOnly(pack).formatVersion)
        val ref = db.chunks.single { it.page == 1800 }.diagrams.single()
        assertArrayEquals(bytes, IllustratedPacks.image(pack, ref, false))
        assertThrows(IllegalArgumentException::class.java) {
            IllustratedPacks.image(pack, ref.copy(caption = "forged"), false)
        }
    }

    @Test fun smallReplyRebuildsFromDiskAndFindsOriginalImageByDescriptionOnly() {
        val workspace = export()
        val request = temp.newFile("request.zip")
        BuilderReview.zip(File(workspace, "review"), request)
        val reply = ZipFile(request).use { zip ->
            assertNull(zip.getEntry("mobile-job.json"))
            assertArrayEquals(png(2), zip.getInputStream(zip.getEntry("media/page-2.png")).use { it.readBytes() })
            complete(zip.getInputStream(zip.getEntry("template.json")).bufferedReader().use { it.readText() })
        }
        val returned = temp.newFile("answer.zip")
        BuilderCore.writeZip(returned, mapOf("reply.json" to reply.toString().toByteArray()))
        val prep = File(temp.root, "prepared.zip")
        val notes = MobileReview.assemble(MobileReview.readReply(returned)!!, temp.root, prep).notes
        assertEquals(listOf("Page 2 · Unclear legend"), notes)
        val pack = File(temp.root, "result.dataeater")
        IllustratedPreparation.build(prep, pack)
        val db = DatabaseReader.openFile(pack)
        assertEquals("My boxes", db.manifest.name)
        assertEquals(pages.map { it.text }, db.chunks.map { it.text })
        val search = SearchEngine(db.chunks)
        val match = search.search("starwheel").single().chunk
        assertEquals(2, match.page)
        assertEquals(listOf("Packing", "Box 2"), match.sourcePage!!.sectionPath)
        assertEquals(1, search.search("sapphire").single().chunk.page)
        assertTrue(search.search("unclear").isEmpty())
        assertArrayEquals(png(2), IllustratedPacks.image(pack, match.diagrams.single(), true))
        assertTrue(match.diagrams.single().sourceSha256 == "sha256:" + doc.fingerprint)
    }

    @Test fun rejectsIncompleteSwappedAndForeignReplies() {
        val workspace = export()
        val template = File(workspace, "review/template.json").readText()
        fun reject(change: (JSONObject, JSONArray) -> Unit) {
            val reply = complete(template)
            change(reply, reply.getJSONArray("pages"))
            val output = File(temp.root, "bad.zip")
            assertThrows(Exception::class.java) { MobileReview.assemble(reply, temp.root, output) }
            assertFalse(output.exists())
        }
        reject { j, _ -> j.put("job", "../something") }
        reject { j, _ -> j.put("job", export().name) }
        reject { j, _ -> j.put("batch", "other") }
        reject { j, _ -> j.put("version", 2) }
        reject { j, a -> j.put("pages", JSONArray().put(a.get(0))) }
        reject { _, a -> a.put(1, a.get(0)) }
        reject { _, a -> a.getJSONObject(0).put("image_id", a.getJSONObject(1).getString("image_id")) }
        reject { _, a -> a.getJSONObject(0).put("image", "media/page-2.png") }
        reject { _, a -> a.getJSONObject(0).put("inspected", false) }
        reject { _, a -> a.getJSONObject(0).put("description", " ") }
        reject { _, a -> a.getJSONObject(0).put("text", "replacement") }
        File(workspace, "review/media/page-2.png").writeBytes(png(1))
        reject { _, _ -> }
        File(workspace, "review/media/page-2.png").writeBytes(png(2))
        File(workspace, "review/sources/source-1.pdf").appendText("changed")
        reject { _, _ -> }
    }

    @Test fun refusesUntrustedZipMembersDuplicateKeysOversizeAndOutgoingZip() {
        val archive = temp.newFile("input.zip")
        for (files in listOf(mapOf("reply.json" to "{}","media/image.png" to "data"),
            mapOf("reply.json" to "{\"job\":1,\"job\":2}"), mapOf("reply.json" to " ".repeat(MobileReview.MAX_REPLY.toInt() + 1)),
            mapOf("template.json" to "{}"))) {
            BuilderCore.writeZip(archive, files.mapValues { it.value.toByteArray() })
            assertThrows(Exception::class.java) { MobileReview.readReply(archive) }
        }
        BuilderCore.writeZip(archive, mapOf("review.json" to "{}".toByteArray()))
        assertNull(MobileReview.readReply(archive))
    }

    @Test fun standardReviewRemainsAvailableForOtherInputs() {
        assertTrue(MobileReview.eligible(listOf(doc), false))
        assertFalse(MobileReview.eligible(listOf(doc), true))
        assertFalse(MobileReview.eligible(listOf(doc, doc), false))
        assertFalse(MobileReview.eligible(listOf(doc.copy(totalPages = 13)), false))
        assertFalse(MobileReview.eligible(listOf(doc.copy(totalPages = 3)), false))
        assertFalse(MobileReview.eligible(listOf(doc.copy(filename = "boxes.txt")), false))
    }

    @Test fun splitRequestsResumeInAnyOrderAndPreservePages() {
        fun manual(n: Int) = doc.copy(totalPages = n, pages = (1..n).map {
            BuilderCore.Page(it, "Room #$it contains a blue carton.")
        })
        assertTrue(MobileReview.eligible(listOf(manual(65)), false))
        assertTrue(File(export(manual(12)), "review/template.json").isFile)
        for (total in listOf(13, 31, 64)) {
            val workspace = export(manual(total))
            val requests = File(workspace, "requests").listFiles()!!.sortedBy { it.name }
            assertEquals((total + 11) / 12, requests.size)
            val replies = requests.mapIndexed { i, file ->
                ZipFile(file).use { zip ->
                    fun read(path: String) = zip.getInputStream(zip.getEntry(path)).use { it.readBytes() }
                    val range = i * 12 + 1..minOf(total, i * 12 + 12)
                    assertEquals(3 + range.count(), zip.size())
                    assertTrue(read("LLM_PROMPT.txt").decodeToString().contains("Inspect all pages."))
                    val text = read("original/pages.txt").decodeToString()
                    for (n in 1..total) assertEquals(n in range, text.contains("Room #$n "))
                    for (n in range) assertArrayEquals(png(n), read("media/page-$n.png"))
                    complete(read("template.json").decodeToString())
                }
            }
            val prep = File(workspace, "prepared.zip")
            fun accept(reply: JSONObject) = MobileReview.assemble(reply, temp.root, prep)
            assertThrows(Exception::class.java) {
                accept(JSONObject(replies.last().toString()).put("batch", replies.first().getString("batch")))
            }
            assertNull(MobileBatches.pending(workspace))
            for (i in replies.indices.reversed()) {
                val outcome = accept(replies[i])
                assertEquals(i == 0, prep.exists())
                assertEquals(i == 0, outcome.waiting == null)
                assertEquals(i == 0, MobileBatches.pending(workspace) == null)
                if (i > 0) {
                    assertEquals(outcome.waiting, accept(replies[i]).waiting)
                    val conflict = JSONObject(replies[i].toString())
                    conflict.getJSONArray("pages").getJSONObject(0).put("description", "Changed reply")
                    assertThrows(Exception::class.java) { accept(conflict) }
                }
            }
            val pack = File(workspace, "result.dataeater")
            IllustratedPreparation.build(prep, pack)
            val db = DatabaseReader.openFile(pack)
            assertEquals(manual(total).pages.map { it.text }, db.chunks.map { it.text })
            for ((i, chunk) in db.chunks.withIndex())
                assertArrayEquals(png(i + 1), IllustratedPacks.image(pack, chunk.diagrams.single(), true))
        }
    }

    private fun linkedPack(vararg lines: String, edit: (Int, JSONObject) -> Unit = { _, _ -> }):
        Pair<MobileReview.Outcome, DatabaseReader.OpenedDatabase> {
        val pages = lines.mapIndexed { i, text -> BuilderCore.Page(i+1, text) }
        val workspace = export(doc.copy(totalPages = pages.size, pages = pages))
        val requests = File(workspace, "requests").listFiles()?.sortedByDescending { it.name }?.map { file ->
            ZipFile(file).use { it.getInputStream(it.getEntry("template.json")).bufferedReader().use { r -> r.readText() } }
        } ?: listOf(File(workspace, "review/template.json").readText())
        val prep = File(workspace, "merged.zip")
        val results = requests.map { template ->
            val reply = complete(template)
            val rows = reply.getJSONArray("pages")
            for (i in 0 until rows.length()) {
                val row = rows.getJSONObject(i)
                edit(row.getInt("page"), row)
            }
            MobileReview.assemble(reply, temp.root, prep)
        }
        val pack = File(workspace, "pack.dataeater")
        IllustratedPreparation.build(prep, pack)
        return results.last() to DatabaseReader.openFile(pack)
    }

    @Test fun figureAndKeyInSeparateZipsAreRetrievedTogether() {
        val lines = Array(13) { "Background material on page ${it+1}." }
        lines[11] = "Figure 3-2. Film transport"
        lines[12] = "Key to Figure 3-2\nA Takeup spindle\nB Pressure roller"
        val (outcome, db) = linkedPack(*lines)
        assertEquals(2, outcome.components)
        val rag = com.dataeater.app.engine.RagEngine(db.chunks, db.sources)
        val hits = rag.retrieve("pressure roller location", 1)
        val fitted = rag.fitContext(hits, 2000)
        assertEquals(listOf(13, 12), fitted.map { it.chunk.page })
        assertEquals(listOf(12, 13), rag.diagrams(fitted).map { it.page })
        assertEquals("primary", rag.diagrams(fitted).first().role)
        assertTrue(rag.buildPrompt("roller", fitted).contains("B Pressure roller"))
        assertTrue(fitted.all { lines[it.chunk.page - 1].contains(it.chunk.text) })
        assertFalse(rag.buildPrompt("roller", fitted).contains("starwheel"))
        val head = hits.first()
        val tight = rag.fitContext(hits, head.sourceTitle.length + head.chunk.section.length + head.chunk.text.length + 60)
        assertEquals(listOf(13), rag.diagrams(tight).map { it.page })
    }

    @Test fun imageCalloutsRequireMatchingSourceRowsAndRespectScope() {
        val key = "P7 Inlet strainer\nP8 Return diffuser"
        fun match(text: String = key, labels: List<String> = listOf("P7","P8"), scope: String = "Packing") =
            linkedPack("Reservoir cutaway", key) { n, row ->
                if (n == 1) row.put("drawing_labels", JSONArray(labels))
                else row.put("legend_rows", JSONArray(text.lines())).put("section_path", JSONArray(listOf(scope,"Index")))
            }
        val (outcome, db) = match()
        assertEquals(2, outcome.components)
        val rag = com.dataeater.app.engine.RagEngine(db.chunks, db.sources)
        val kept = rag.fitContext(rag.retrieve("return diffuser location"), 3000)
        assertEquals(1, rag.diagrams(kept).first().page)
        assertEquals(0, match("P7 Fabricated item\nP8 Return diffuser").first.components)
        assertEquals(0, match(labels=listOf("P7")).first.components)
        assertEquals(0, match(scope="Different variant").first.components)
        assertThrows(Exception::class.java) { match(labels=listOf("../bad")) }
    }

    @Test fun ambiguityAndInlineReferencesDoNotCreateLinks() {
        val key = "Legend for Fig. 8\n1 Clamping ring\n2 Filter mesh"
        assertEquals(0, linkedPack("See Figure 8. Pump", key).first.components)
        assertEquals(0, linkedPack("Fig. 8. Pump", "Fig. 8. Filter", key).first.components)
        assertEquals(0, linkedPack("Fig. 8. Pump", key + "\n1 Wing nut").first.components)
        assertEquals(0, linkedPack("1 2 3", "Key\n1 Vent cap\n2 Vent hose").first.components)
        assertEquals(2, linkedPack("Рис. 6 — Корпус", "Обозначения к рис. 6\n1 Шкив\n2 Ремень").first.components)
        assertEquals(2, linkedPack("A B C", "Key\nA Mixing paddle\nB Drive axle").first.components)
    }

    @Test fun verticalLabelsMatchLiteralRowsOnSamePageButNotAcrossTwoDrawings() {
        val parts = "1 - Latch spring\n2 - Release button\n3 - Cover plate"
        val (result, db) = linkedPack("Panel\n3\n2\n1\n$parts")
        assertEquals(3, result.components)
        val match = SearchEngine(db.chunks).search("release button").first().chunk
        assertTrue(match.searchContext.contains("Release button"))
        assertEquals(1, match.diagrams.single().page)
        assertEquals(0, linkedPack("3\n2\n1\n$parts\nSecond panel\n1\n2\n3\n$parts").first.components)
    }

    @Test fun priorRepliesWithoutAnyDrawingHintsStillCompile() {
        val (result, db) = linkedPack("A sentence about illustrated manuals.") { _, row ->
            row.remove("drawing_labels")
            row.remove("legend_rows")
        }
        assertEquals(0, result.components)
        assertEquals("A sentence about illustrated manuals.", db.chunks.single().text)
    }

    @Test fun drawingFirstCanRecoverItsLegendWithoutPromotingUnrelatedRows() {
        val (_, db) = linkedPack("Figure 14. Apron spindle assembly diagram", "Key to Figure 14\nA Apron spindle\nB Upper cradle")
        val rag = com.dataeater.app.engine.RagEngine(db.chunks, db.sources)
        val hits = rag.retrieve("Apron spindle assembly diagram", 1)
        assertEquals(listOf(1,2), hits.map { it.chunk.page })
        assertEquals(1, rag.diagrams(rag.fitContext(hits,2000)).first().page)
        assertTrue(rag.retrieve("assembly diagram", 1).none { it.chunk.page == 2 })
    }
}
