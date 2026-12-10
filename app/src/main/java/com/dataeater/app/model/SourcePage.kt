package com.dataeater.app.model

/** Shared page navigation metadata. Descriptions help find evidence; they do not replace it. */
data class SourcePage(
    val sourceId: String,
    val page: Int,
    val printedPage: String,
    val sectionPath: List<String>,
    val description: String,
)
