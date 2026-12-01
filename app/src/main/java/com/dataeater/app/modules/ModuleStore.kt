package com.dataeater.app.modules

import java.io.File
import java.io.InputStream
import com.dataeater.app.actions.ActionPacks

/** Bounded immutable imports into app-private storage. No archive extraction or executable code. */
class ModuleStore(private val folder: File) {
    fun find(fingerprint: String): Modules.Definition? {
        if (!Regex("[0-9a-f]{64}").matches(fingerprint)) return null
        val container = File(folder, "$fingerprint.dataeater")
        if (container.exists()) return runCatching { PackContainers.read(container).also { require(it.fingerprint == fingerprint) } }.getOrNull()
        val file = File(folder, "$fingerprint.json")
        if (!file.isFile || file.length() > ActionPacks.MAX_BYTES) return null
        return runCatching { val raw = file.readText(Charsets.UTF_8); require(Modules.digest(raw) == fingerprint); Modules.parse(raw) }.getOrNull()
    }
    fun all(): List<Modules.Definition> = folder.listFiles().orEmpty().filter { it.isFile && it.extension in setOf("json", "dataeater") }
        .sortedWith(compareByDescending<File> { it.lastModified() }.thenBy { it.name }).take(100).mapNotNull { file ->
            runCatching { find(file.nameWithoutExtension) }.getOrNull()
        }.distinctBy { it.id }
    fun remove(fingerprint: String) {
        require(Regex("[0-9a-f]{64}").matches(fingerprint))
        listOf("json", "dataeater").forEach { extension ->
            val file = File(folder, "$fingerprint.$extension")
            require(!file.exists() || file.delete()) { "Could not remove pack." }
        }
    }
    fun install(input: InputStream): Modules.Definition {
        val output = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(4096)
        while (output.size() <= PackContainers.MAX_BYTES) {
            val count = input.read(buffer, 0, minOf(buffer.size, PackContainers.MAX_BYTES + 1 - output.size()))
            if (count < 0) break
            require(count > 0) { "Could not read pack." }
            output.write(buffer, 0, count)
        }
        val bytes = output.toByteArray()
        require(bytes.size <= PackContainers.MAX_BYTES) { "Pack exceeds 128 KB." }
        val zipped = bytes.size >= 4 && bytes[0] == 0x50.toByte() && bytes[1] == 0x4b.toByte()
        require(folder.isDirectory || folder.mkdirs()) { "Could not create pack storage." }
        val staging = File.createTempFile("validate-", ".tmp", folder)
        val definition = try {
            if (zipped) { staging.writeBytes(bytes); PackContainers.read(staging) }
            else {
                require(bytes.size <= ActionPacks.MAX_BYTES) { "Pack instructions exceed 32 KB." }
                Modules.parse(Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes)).toString())
            }
        } finally { staging.delete() }
        val target = File(folder, "${definition.fingerprint}.${if (zipped) "dataeater" else "json"}")
        if (target.exists()) return definition
        require(folder.listFiles().orEmpty().count { it.extension in setOf("json", "dataeater") } < 100) { "Remove unused packs before adding more." }
        val temporary = File.createTempFile("import-", ".tmp", folder)
        try { temporary.writeBytes(bytes); require(temporary.renameTo(target)) { "Could not save pack." } }
        finally { temporary.delete() }
        return definition
    }
}
