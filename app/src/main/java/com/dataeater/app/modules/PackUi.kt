package com.dataeater.app.modules

import org.json.JSONObject

/** Declarative UI only: no expressions, scripts, URLs, grants or executable callbacks. */
object PackUi {
    data class Button(val label: String, val command: String)
    data class Card(val title: String, val text: String, val buttons: List<Button>)
    data class FileReview(val defaultSource:String="downloads",val batchSize:Int=15,val ocr:String="auto")
    data class Page(val start: Card, val panels: Set<String>, val workflow: String? = null, val fileReview:FileReview? = null)
    fun allows(page: Page, command: String): Boolean = when (command) {
        "/help" -> true
        "/folder", "/change-folder", "/default-folder", "/scan" -> "folder_scope" in page.panels
        "/names" -> "pdf_names" in page.panels
        "/plan", "/check", "/cancel" -> "proposal_review" in page.panels
        else -> false
    }
    fun parse(o: JSONObject, definition: Modules.Definition): Page {
        fun keys(value: JSONObject, expected: Set<String>) { require(value.keys().asSequence().toSet() == expected) { "Unknown or missing interface field." } }
        fun text(value: JSONObject, key: String, max: Int): String = (value.opt(key) as? String)?.takeIf {
            it.isNotBlank() && it.length <= max && it.none { c -> c.isISOControl() && c != '\n' }
        } ?: error("Invalid interface $key.")
        val fields = o.keys().asSequence().toSet()
        require(fields == setOf("version", "start", "panels") || fields == setOf("version", "start", "panels", "workflow"))
        var review:FileReview?=null
        val workflow = when(val value=o.opt("workflow")) {
            null -> null
            is String -> { require(value=="sorted-folder-v1" && definition.canRead && definition.canPlan && definition.canName){"Unsupported workflow."};review=FileReview();value }
            is JSONObject -> {
                keys(value,setOf("tool","default_source","batch_size","ocr"))
                require(value.opt("tool")=="files.review" && definition.canRead && definition.canPlan && definition.canName){"Unsupported workflow tool or capabilities."}
                val source=text(value,"default_source",20);require(source in setOf("downloads","selected"))
                val batch=value.opt("batch_size");require(batch is Int && batch in 1..15){"Review batch must contain1–15 candidates."}
                val ocr=text(value,"ocr",10);require(ocr in setOf("auto","off"))
                review=FileReview(source,batch,ocr);"files.review"
            }
            else -> error("Invalid workflow.")
        }
        require(o.opt("version") == 1) { "Unsupported pack interface version." }
        val start = o.optJSONObject("start") ?: error("Missing start card.")
        keys(start, setOf("title", "text", "buttons"))
        val buttons = start.optJSONArray("buttons") ?: error("Missing pack buttons.")
        require(buttons.length() in 1..6)
        val permitted = buildSet {
            add("/help")
            if (definition.canRead) { add("/folder"); add("/change-folder"); add("/default-folder"); add("/scan") }
            if (definition.canPlan) { add("/plan"); add("/check"); add("/cancel") }
            if (definition.canName) add("/names")
        }
        val mapped = (0 until buttons.length()).map { index ->
            val button = buttons.optJSONObject(index) ?: error("Invalid interface button.")
            keys(button, setOf("label", "command"))
            val command = text(button, "command", 20)
            require(command in permitted) { "Unsupported interface command." }
            Button(text(button, "label", 50), command)
        }
        require(mapped.map { it.command }.distinct().size == mapped.size) { "Duplicate interface command." }
        val panels = o.optJSONArray("panels") ?: error("Missing pack panels.")
        require(panels.length() in 1..3)
        val names = (0 until panels.length()).map { panels.opt(it) as? String ?: error("Invalid panel.") }
        require(names.distinct().size == names.size && names.all { it in setOf("folder_scope", "pdf_names", "proposal_review") }) { "Unsupported pack panel." }
        require("folder_scope" !in names || definition.canRead)
        require("pdf_names" !in names || definition.canName)
        require("proposal_review" !in names || definition.canPlan)
        require((mapped.none { it.command in setOf("/folder", "/change-folder", "/default-folder", "/scan") } || "folder_scope" in names) &&
            (mapped.none { it.command == "/names" } || "pdf_names" in names) &&
            (mapped.none { it.command in setOf("/plan", "/check", "/cancel") } || "proposal_review" in names)) { "A command needs its corresponding panel." }
        return Page(Card(text(start, "title", 100), text(start, "text", 2000), mapped), names.toSet(), workflow,review)
    }
}
