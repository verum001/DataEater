package com.dataeater.app.modules

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class PackWorkflowTest {
    private fun source() = java.io.File("../examples/packs/downld_sorter/pack.json").readText()
    @Test fun workflowIsDeclarativeAndBounded() {
        val module=Modules.parse(source())
        assertEquals("files.review",module.ui!!.workflow)
        assertEquals(15,module.ui!!.fileReview!!.batchSize)
        assertEquals(listOf("Start", "Choose source folder", "Use Downloads"),module.ui!!.start.buttons.map{it.label})
        for (value in listOf("javascript:run()", "shell", "unknown")) {
            val o=JSONObject(source());o.getJSONObject("chat_ui").put("workflow",value)
            try { Modules.parse(o.toString());fail("Unknown workflow") } catch (_:IllegalArgumentException) {}
        }
    }
    @Test fun legacyCardsKeepTheirOwnMappings() {
        val o=JSONObject(source());o.getJSONObject("chat_ui").remove("workflow")
        assertNull(Modules.parse(o.toString()).ui!!.workflow)
    }
    @Test fun updatedPackIsListedOnceWithoutLosingHistoricalIdentity() {
        val dir=java.nio.file.Files.createTempDirectory("pack-history").toFile()
        try {
            val store=ModuleStore(dir)
            val old=store.install(source().byteInputStream())
            java.io.File(dir,"${old.fingerprint}.json").setLastModified(1000)
            val changed=JSONObject(source()).put("description","Updated synthetic description").toString()
            val updated=store.install(changed.byteInputStream())
            assertEquals(listOf(updated),store.all())
            assertEquals(old,store.find(old.fingerprint))
            assertEquals(updated,store.find(updated.fingerprint))
        } finally {dir.deleteRecursively()}
    }
    @Test fun oldDisplayNameDoesNotChangeIntegrityOrHistoricalFingerprint() {
        val raw=JSONObject(source()).put("name","Downloads Sorter").toString()
        val definition=Modules.parse(raw)
        assertEquals("Downloads Sorter",definition.name)
        assertEquals("Downloads Sorter",definition.displayName)
        assertEquals(Modules.digest(raw),definition.fingerprint)
        assertTrue(PackUi.allows(definition.ui!!,"/change-folder"))
        assertTrue(PackUi.allows(definition.ui!!,"/default-folder"))
        assertEquals("/default-folder",Modules.command("/default-folder"))
    }

}
