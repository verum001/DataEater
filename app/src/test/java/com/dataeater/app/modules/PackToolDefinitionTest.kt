package com.dataeater.app.modules

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class PackToolDefinitionTest {
    private fun source()=JSONObject(java.io.File("../examples/packs/downld_sorter/pack.json").readText())
    @Test fun unrelatedPackIdsUseDeclaredToolsTitleButtonsAndOptions() {
        val o=source().put("id","example.document-review").put("name","My document review")
        o.getJSONObject("chat_ui").getJSONObject("start").put("title","A pack-defined title")
        o.getJSONObject("chat_ui").getJSONObject("workflow").put("batch_size",2).put("default_source","selected").put("ocr","off")
        val d=Modules.parse(o.toString());assertEquals("My document review",d.displayName);assertEquals("A pack-defined title",d.ui!!.start.title)
        assertEquals(PackUi.FileReview("selected",2,"off"),d.ui!!.fileReview);assertTrue(d.canName)
    }
    @Test fun noExplicitKnowledgeActionTypeIsNeededForNewPacks() {
        val o=source();assertFalse(o.has("type"));assertEquals(Modules.Kind.ACTION,Modules.parse(o.toString()).kind)
        o.remove("action_pack");o.remove("chat_ui");o.put("database","synthetic.dataeater")
        assertEquals(Modules.Kind.KNOWLEDGE,Modules.parse(o.toString()).kind)
    }
    @Test fun unsupportedToolInputsNeverBecomeExecutableAuthority() {
        for((key,value) in listOf("tool" to "shell.run","batch_size" to 16,"batch_size" to 0,"default_source" to "/sdcard","ocr" to "online","script" to "run")) {
            val o=source();o.getJSONObject("chat_ui").getJSONObject("workflow").put(key,value)
            try{Modules.parse(o.toString());fail("Unsafe tool setting $key accepted")}catch(_:IllegalArgumentException){}
        }
        val o=source();o.getJSONObject("action_pack").put("allowed_tools",org.json.JSONArray(listOf("files.list","files.read_metadata")))
        try{Modules.parse(o.toString());fail("Missing write capabilities accepted")}catch(_:IllegalArgumentException){}
    }
    @Test fun legacyWorkflowAndTypeRemainCompatibleWithoutPackIdChecks() {
        val o=source().put("format","dataeater-module").put("type","action").put("id","legacy.other-pack")
        o.getJSONObject("chat_ui").put("workflow","sorted-folder-v1")
        assertEquals(PackUi.FileReview(),Modules.parse(o.toString()).ui!!.fileReview)
    }    @Test fun removingAReferencePackMustNotTargetItsReferencedDocumentFile() {
        val reference=source().put("database","synthetic.dataeater")
        assertFalse(Modules.parse(reference.toString()).isDocumentFile)
        reference.remove("action_pack");reference.remove("chat_ui")
        assertFalse(Modules.parse(reference.toString()).isDocumentFile)
        assertTrue(Modules.knowledge("synthetic.dataeater").isDocumentFile)
    }

}
