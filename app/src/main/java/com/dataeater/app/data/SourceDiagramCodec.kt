package com.dataeater.app.data

import com.dataeater.app.model.SourceDiagram
import org.json.JSONArray
import org.json.JSONObject

/** Saved chats carry bounded references; all image bytes are reverified when displayed. */
object SourceDiagramCodec {
    const val MAX_PER_MESSAGE = 8
    fun encode(items: List<SourceDiagram>): JSONArray = JSONArray().apply {
        items.take(MAX_PER_MESSAGE).filter { it.valid() }.forEach { d -> put(JSONObject().apply {
            put("pack", d.packName); put("pack_sha256", d.packSha256); put("figure_id", d.figureId)
            put("source_id", d.sourceId); put("source_sha256", d.sourceSha256); put("page", d.page)
            put("printed_page", d.printedPage); put("caption", d.caption); put("applicability", d.applicability)
            put("role", d.role); put("description", d.description); put("source_title", d.sourceTitle); put("asset", d.asset); put("asset_sha256", d.assetSha256)
            put("full_page_asset", d.fullPageAsset); put("full_page_sha256", d.fullPageSha256)
        }) }
    }
    fun decode(array: JSONArray?): List<SourceDiagram> {
        if (array == null || array.length() > MAX_PER_MESSAGE) return emptyList()
        return (0 until array.length()).mapNotNull { i -> runCatching {
            val j = array.getJSONObject(i)
            fun string(key: String) = j.get(key) as String
            SourceDiagram(string("pack"), string("pack_sha256"), string("figure_id"), string("source_id"),
                string("source_sha256"), j.get("page") as Int, string("printed_page"), string("caption"),
                string("applicability"), string("source_title"), string("asset"), string("asset_sha256"),
                string("full_page_asset"), string("full_page_sha256"),
                if (j.has("description")) string("description") else "",
                if (j.has("role")) string("role") else "primary").takeIf { it.valid() }
        }.getOrNull() }.distinctBy { it.identity }
    }
}
