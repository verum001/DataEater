package com.dataeater.app.modules

import com.dataeater.app.data.DatabaseIntegrity
import com.dataeater.app.data.DatabaseReader
import com.dataeater.app.actions.ActionPacks
import java.io.File
import java.nio.ByteBuffer
import java.util.zip.ZipFile

/** Action and knowledge packs share the .dataeater ZIP envelope. No entry is extracted. */
object PackContainers {
    const val MAX_BYTES = 128 * 1024
    private const val ENTRY_LIMIT = 32768L
    private fun text(bytes: ByteArray) = Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()

    /** Classification only; loading always performs the complete validation below. */
    fun isAction(file: File): Boolean = runCatching {
        if (!file.isFile || file.length() > com.dataeater.app.data.DatabaseLimits.MAX_PACKAGE_BYTES) return@runCatching false
        java.util.zip.ZipInputStream(file.inputStream()).use { zip ->
            val manifest = zip.nextEntry ?: return@use false
            if (manifest.name != "manifest.json" || manifest.isDirectory) return@use false
            val bytes = DatabaseReader.readEntryWithLimit(zip, "manifest.json", ENTRY_LIMIT)
            ActionPacks.json(text(bytes)).opt("pack_type") == "action"
        }
    }.getOrDefault(false)

    fun read(file: File): Modules.Definition {
        require(file.isFile && file.length() in 1..MAX_BYTES) { "Action pack exceeds 128 KB." }
        require(isAction(file)) { "Action pack must begin with its manifest." }
        ZipFile(file).use { zip ->
            val entries = zip.entries()
            val names = mutableSetOf<String>()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                require(!entry.isDirectory && entry.name in setOf("manifest.json", "pack.json") && names.add(entry.name)) {
                    "Unexpected or duplicate pack entry."
                }
            }
            require(names == setOf("manifest.json", "pack.json")) { "Incomplete action pack." }
        }
        fun entry(name: String) = DatabaseReader.readBytesFromPackage({ file.inputStream() }, name, ENTRY_LIMIT, 2, ENTRY_LIMIT * 2)
        val manifestText = text(entry("manifest.json"))
        val manifest = ActionPacks.json(manifestText)
        require(manifest.keys().asSequence().toSet() == setOf("format", "format_version", "pack_type", "pack_id", "name", "encryption", "files")) { "Unknown action-pack manifest field." }
        require(manifest.opt("format") == "dataeater" && manifest.opt("format_version") == 1 && manifest.opt("pack_type") == "action" && manifest.opt("encryption") == "none") { "Unsupported action-pack container." }
        val payload = entry("pack.json")
        DatabaseIntegrity.verify(manifestText, "pack.json", payload)
        require(manifest.getJSONObject("files").keys().asSequence().toSet() == setOf("pack.json")) { "Unexpected pack files." }
        val definition = Modules.parse(text(payload))
        require(definition.actionText == null || definition.ui != null) { "A pack using phone tools requires a chat interface." }
        require(manifest.opt("pack_id") == definition.id && manifest.opt("name") == definition.name) { "Pack identity mismatch." }
        return definition
    }
}
