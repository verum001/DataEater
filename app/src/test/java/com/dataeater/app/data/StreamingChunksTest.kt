package com.dataeater.app.data

import org.junit.Assert.*
import org.junit.Test
import org.json.JSONObject
import java.io.File
import java.util.zip.ZipOutputStream
import java.util.zip.ZipEntry
import java.security.MessageDigest

class StreamingChunksTest {
    private fun line(text: String) = JSONObject().put("id","c").put("source_id","s").put("page",17)
        .put("page_end",18).put("section","Electrical").put("text",text).put("search_context","original labels").toString()
    @Test fun exactParityForUnicodeAndLineTerminatorsAcrossBufferBoundaries() {
        val row=line("Давление 12 В. Do not disconnect. "+"αβ".repeat(9000))
        for (sep in listOf("\n","\r\n","\r")) {
            val text=sep+"  "+sep+row+sep
            assertEquals(DatabaseReader.parseChunks(text),DatabaseReader.parseChunks(text.toByteArray()))
        }
    }
    @Test fun damagedUtf8AtBeginningOrAfterValidPassagesIsNeverReturned() {
        for (bytes in listOf(byteArrayOf(0xc3.toByte()),line("Good original text").toByteArray()+byteArrayOf(10,0xc3.toByte()))) {
            val error=assertThrows(DatabaseReader.DataEaterException::class.java) { DatabaseReader.parseChunks(bytes) }
            assertTrue(error.message!!.contains("encoding"))
        }
    }
    @Test fun duplicateFieldsAndInvalidJsonRetainSafetyChecks() {
        for (text in listOf("""{"id":"c","id":"d","source_id":"s","text":"x"}""",line("safe")+"\n[")) {
            assertThrows(Exception::class.java) { DatabaseReader.parseChunks(text.toByteArray()) }
        }
    }
    @Test fun actualOpenVerifiesRawBytesBeforeParsingAndRefusesLateDamage() {
        val sources="""[{"id":"s","title":"Invented"}]""".toByteArray()
        fun hash(b: ByteArray)="sha256:"+MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it.toInt() and 255) }
        val raw=(line("Pressure 12 V. Stop first.")+"\n").toByteArray()
        val manifest=JSONObject("""{"format":"dataeater","format_version":1,"database_id":"stream-test","encryption":"none","counts":{"documents":1,"chunks":1}}""")
            .put("files",JSONObject().put("sources.json",JSONObject().put("sha256",hash(sources))).put("chunks.jsonl",JSONObject().put("sha256",hash(raw))))
        val file=File.createTempFile("stream-", ".dataeater")
        try {
            for (tamper in listOf(false,true)) {
                ZipOutputStream(file.outputStream()).use { z -> for ((name,bytes) in listOf("manifest.json" to manifest.toString().toByteArray(),"sources.json" to sources,"chunks.jsonl" to (if(tamper)raw+byteArrayOf(0xc3.toByte()) else raw))) { z.putNextEntry(ZipEntry(name));z.write(bytes);z.closeEntry() } }
                if(tamper)assertThrows(DatabaseReader.IntegrityException::class.java) { DatabaseReader.openFile(file) }
                else assertEquals("Pressure 12 V. Stop first.",DatabaseReader.openFile(file).chunks.single().text)
            }
        } finally { file.delete() }
    }
}
