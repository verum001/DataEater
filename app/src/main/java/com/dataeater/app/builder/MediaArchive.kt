package com.dataeater.app.builder

import com.dataeater.app.data.DatabaseIntegrity
import com.dataeater.app.data.IllustratedPacks
import java.io.File
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.json.JSONObject

/** PNGs are already compressed. Copy one verified asset at a time without building a media map. */
internal object MediaArchive {
    fun checkSpace(directory: File, bytes: Long) {
        val available = directory.usableSpace
        require(available > bytes + 16L * 1024 * 1024) {
            "Insufficient free space for this manual. Free storage and try again."
        }
    }

    fun write(output: File, metadata: Map<String, ByteArray>, images: Set<String>,
              fingerprints: JSONObject, read: (String) -> ByteArray) {
        val bytes = images.sumOf { fingerprints.getJSONObject(it).getLong("bytes").also { size ->
            require(size in 33..IllustratedPacks.IMAGE_LIMIT) { "Invalid image size." }
        } }
        checkSpace(output.absoluteFile.parentFile!!, bytes + metadata.values.sumOf { it.size.toLong() })
        ZipOutputStream(output.outputStream().buffered()).use { zip ->
            for ((name, data) in metadata) {
                BuilderCore.checkpoint()
                zip.putNextEntry(ZipEntry(name))
                zip.write(data)
                zip.closeEntry()
            }
            for (name in images) {
                BuilderCore.checkpoint()
                val data = read(name)
                DatabaseIntegrity.verifyMember(fingerprints, name, data)
                IllustratedPacks.pngDimensions(data)
                zip.putNextEntry(ZipEntry(name).apply {
                    method = ZipEntry.STORED
                    size = data.size.toLong()
                    crc = CRC32().apply { update(data) }.value
                })
                zip.write(data)
                zip.closeEntry()
            }
        }
    }
}
