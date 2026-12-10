package com.dataeater.app.data

/** An in-memory search collection. Original files and their identifiers stay unchanged. */
object DatabaseCollection {
    private const val MAX_TEXT_BYTES = 64L * 1024 * 1024
    private const val MAX_PASSAGES = 100_000

    fun checkSize(bytes: Long, passages: Long) {
        if (bytes > MAX_TEXT_BYTES || passages > MAX_PASSAGES) {
            throw DatabaseReader.DataEaterException(
                "These databases are too large to search together. Choose one database instead.",
            )
        }
    }

    fun combine(
        databases: List<DatabaseReader.OpenedDatabase>,
        excluded: List<String> = emptyList(),
    ): DatabaseReader.OpenedDatabase {
        require(databases.isNotEmpty())
        var bytes = 0L
        var count = 0L
        for (database in databases) {
            count += database.chunks.size
            for (chunk in database.chunks) {
                bytes += chunk.text.toByteArray(Charsets.UTF_8).size
                bytes += chunk.searchContext.toByteArray(Charsets.UTF_8).size
            }
            database.chunks.mapNotNull { it.sourcePage }.distinct().forEach { page ->
                bytes += (page.description + page.printedPage + page.sectionPath.joinToString(" ")).toByteArray(Charsets.UTF_8).size
            }
            database.chunks.flatMap { it.diagrams }.distinctBy { it.identity }.forEach { diagram ->
                bytes += (diagram.caption + diagram.description).toByteArray(Charsets.UTF_8).size
            }
            database.sources.forEach { bytes += it.hierarchyJson?.toByteArray(Charsets.UTF_8)?.size ?: 0 }
            checkSize(bytes, count)
        }
        val sources = databases.flatMapIndexed { index, database ->
            database.sources.map { source ->
                source.copy(id = "$index:${source.id}",
                    title = "${source.title} (${database.fileName.ifBlank { database.manifest.name }})",
                    hierarchyJson = source.hierarchyJson?.let { com.dataeater.app.engine.HierarchyNavigation.namespace(it, index.toString()) })
            }
        }
        val chunks = databases.flatMapIndexed { index, database ->
            val pages = database.chunks.mapNotNull { it.sourcePage }.distinct().associateWith { it.copy(sourceId = "$index:${it.sourceId}") }
            database.chunks.map { it.copy(id = "$index:${it.id}", sourceId = "$index:${it.sourceId}", sourcePage = pages[it.sourcePage]) }
        }
        val description = "Searching: " + databases.joinToString { it.fileName.ifBlank { it.manifest.name } } +
            if (excluded.isEmpty()) "" else ". Unavailable databases excluded: ${excluded.joinToString()}"
        val scopeBytes = java.io.ByteArrayOutputStream()
        java.io.DataOutputStream(scopeBytes).use { data ->
            databases.forEach { db -> listOf(db.fileName, db.manifest.databaseId).forEach { part ->
                val encoded = part.toByteArray(Charsets.UTF_8); data.writeInt(encoded.size); data.write(encoded)
            } }
            // Preserve legacy scope IDs; illustrated collections additionally bind exact pack bytes.
            if (databases.any { it.contentSha256 != null }) {
                data.writeInt(-2)
                databases.forEach { data.writeUTF(it.contentSha256.orEmpty()) }
            }
        }
        val scopeId = java.security.MessageDigest.getInstance("SHA-256").digest(scopeBytes.toByteArray())
            .joinToString("") { "%02x".format(it) }
        return DatabaseReader.OpenedDatabase(
            manifest = databases.first().manifest.copy(
                databaseId = "collection:" + scopeId, name = DatabaseChoice.ALL,
                description = description, language = "multiple", license = "See each source database",
                encryption = "none", creatorPublicKey = "", contact = "", creator = "",
                documentCount = sources.size, chunkCount = chunks.size,
            ), chunks = chunks, sources = sources,
        )
    }
}
