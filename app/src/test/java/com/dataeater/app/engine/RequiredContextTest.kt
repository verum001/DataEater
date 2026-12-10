package com.dataeater.app.engine

import com.dataeater.app.builder.BuilderHierarchy
import com.dataeater.app.data.SourceDiagramCodec
import com.dataeater.app.model.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class RequiredContextTest {
    private val chunks = listOf(Chunk("fact", "s", "Service", 1, "Invented fuse F12 rating is 9 A."),
        Chunk("warning", "s", "Conditions", 1, "Disconnect fixture power. Only serial numbers above 8000."),
        Chunk("other", "s", "Service", 1, "An invented general inspection procedure."))
    private fun tree(): JSONObject {
        val rows=JSONArray(chunks.map { JSONObject().put("id",it.id).put("source_id",it.sourceId).put("page",it.page) })
        val t=BuilderHierarchy.fromPassages("s","Invented",1,rows,"legacy")
        val nodes=t.getJSONArray("nodes")
        for(i in 0 until nodes.length()) nodes.getJSONObject(i).put("status","reviewed").put("origin","manual")
        return t.put("version",2).put("required_context",JSONObject().put("fact",JSONArray(listOf("warning"))))
    }
    private fun rag(t: JSONObject = tree()) = RagEngine(chunks,listOf(SourceInfo("s","Invented","",0,t.toString())))
    @Test fun exactCodeStillNeedsPrimaryEvidenceAndRequiredConditionEntersPrompt() {
        val e=rag();val hits=e.retrieve("fuse F12",1)
        assertEquals(listOf("fact"),hits.map { it.chunk.id })
        val fitted=e.fitContext(hits,2000)
        assertEquals(listOf("fact","warning"),fitted.map { it.chunk.id })
        assertTrue(e.buildPrompt("F12",fitted).contains("Required source context for [1]"))
        assertTrue(e.retrieve("fuse F13").isEmpty())
    }
    @Test fun aFactNeverSurvivesWithoutWholeRequiredEvidence() {
        val e=rag();val hit=e.retrieve("F12",1)
        val factOnlyCost=chunks[0].text.length+"Invented".length+"Service".length+60
        assertTrue(e.fitContext(hit,factOnlyCost+1).isEmpty())
        val full=e.fitContext(hit,2000);val cost=full.sumOf { it.chunk.text.length+it.sourceTitle.length+it.chunk.section.length+60 + if(it.requiredFor.isEmpty()) 0 else "Required source context for [000000]".length }
        assertEquals(2,e.fitContext(hit,cost).size);assertTrue(e.fitContext(hit,cost-1).isEmpty())
    }
    @Test fun sharedRequirementsDeduplicateAndRetainBothOwners() {
        val t=tree();t.getJSONObject("required_context").put("other",JSONArray(listOf("warning")))
        val e=rag(t);val hits=e.retrieve("invented",3);val fitted=e.fitContext(hits,4000)
        assertEquals(1,fitted.count { it.chunk.id=="warning" })
        assertEquals(setOf("fact","other"),fitted.single { it.chunk.id=="warning" }.requiredFor.toSet())
        assertEquals(2,e.fitContext(hits.take(1),2000).size)
    }
    @Test fun malformedOrUnreviewedDependenciesFailClosed() {
        val changes=listOf<(JSONObject)->Unit>(
            { it.getJSONObject("required_context").put("fact",JSONArray(listOf("missing"))) },
            { it.getJSONObject("required_context").put("fact",JSONArray(listOf("fact"))) },
            { it.getJSONObject("required_context").put("fact",JSONArray(listOf("warning","warning"))) },
            { it.getJSONObject("required_context").put("fact",JSONArray()) },
            { it.getJSONObject("required_context").put("warning",JSONArray(listOf("other"))) },
            { it.getJSONArray("nodes").getJSONObject(0).put("status","candidate") },
            { it.put("version",1) }, { it.put("version",3) },
            { it.getJSONObject("required_context").put("fact",JSONArray(listOf(1))) })
        for(change in changes) {
            val t=tree();change(t)
            try { HierarchyNavigation(listOf(SourceInfo("s","Invented","",0,t.toString())),chunks);fail(t.toString()) }
            catch(_:IllegalArgumentException) {} catch(_:org.json.JSONException) {}
        }
    }
    @Test fun namespaceRewritesRequiredKeysAndTargets() {
        val mapped=JSONObject(HierarchyNavigation.namespace(tree().toString(),"2"))
        assertEquals("2:warning",mapped.getJSONObject("required_context").getJSONArray("2:fact").getString(0))
        val rows=chunks.map { it.copy(id="2:${it.id}",sourceId="2:s") }
        val nav=HierarchyNavigation(listOf(SourceInfo("2:s","Invented","",0,mapped.toString())),rows)
        assertEquals("2:warning",nav.required(rows.first()).single().id)
    }
    @Test fun legacyMetadataAndSavedReferencesRemainReadable() {
        val t=tree().put("version",1);t.remove("required_context")
        val e=rag(t);assertTrue(e.retrieve("F12",1).single().requiredContext.isEmpty())
        val ref=SourceDiagram("fixture.dataeater","a".repeat(64),"f","s","sha256:"+"b".repeat(64),1,"1","Original fixture","","Invented","media/f.png","sha256:"+"c".repeat(64),"media/f.png","sha256:"+"c".repeat(64))
        val saved=SourceDiagramCodec.encode(listOf(ref.copy(role="support")))
        assertEquals("support",SourceDiagramCodec.decode(saved).single().role)
        saved.getJSONObject(0).remove("role");assertEquals("primary",SourceDiagramCodec.decode(saved).single().role)
        saved.getJSONObject(0).put("role","unrecognised");assertTrue(SourceDiagramCodec.decode(saved).isEmpty())
    }
}
