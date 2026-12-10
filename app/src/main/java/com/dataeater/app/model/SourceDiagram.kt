package com.dataeater.app.model

/** Immutable source reference, never an AI-generated URL or a cached image blob. */
data class SourceDiagram(
    val packName: String,
    val packSha256: String,
    val figureId: String,
    val sourceId: String,
    val sourceSha256: String,
    val page: Int,
    val printedPage: String,
    val caption: String,
    val applicability: String,
    val sourceTitle: String,
    val asset: String,
    val assetSha256: String,
    val fullPageAsset: String,
    val fullPageSha256: String,
    val description: String = "",
    val role: String = "primary",
) {
    val identity: String get() = "$packSha256:$figureId"
    val citation: String get() = "$sourceTitle — $printedPage — PDF page $page"

    fun valid(): Boolean = validPackName(packName) && HEX.matches(packSha256) && ID.matches(figureId) &&
        sourceId.isNotBlank() && sourceId.length <= 256 && SHA.matches(sourceSha256) && page in 1..100_000 &&
        printedPage.length in 1..160 && caption.length in 1..500 && applicability.length <= 1000 &&
        sourceTitle.length in 1..500 && ASSET.matches(asset) && ASSET.matches(fullPageAsset) &&
        SHA.matches(assetSha256) && SHA.matches(fullPageSha256) && description.length <= 2000 && role in setOf("primary", "support")

    companion object {
        val HEX = Regex("[0-9a-f]{64}")
        val SHA = Regex("sha256:[0-9a-f]{64}")
        val ID = Regex("[A-Za-z0-9][A-Za-z0-9_.-]{0,95}")
        val ASSET = Regex("media/[A-Za-z0-9][A-Za-z0-9_.-]{0,95}\\.png")
        fun validPackName(value: String): Boolean = value.length in 1..255 &&
            value.endsWith(".dataeater", ignoreCase = true) && value.none { it == '/' || it == '\\' || it.isISOControl() }
    }
}
