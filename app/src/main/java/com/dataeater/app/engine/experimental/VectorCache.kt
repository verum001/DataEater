package com.dataeater.app.engine.experimental

import java.io.*
import java.security.MessageDigest

/** Derived vectors only, in an application-private directory. Protected packs must use memory only. */
internal class VectorCache(private val directory: File, private val maxBytes: Long) {
    private fun file(key: String): File {
        require(key.matches(Regex("[0-9a-f]{64}")))
        require(directory.isDirectory && directory.canonicalFile == directory.absoluteFile)
        val target = File(directory, "$key.vectors")
        require(target.canonicalFile == target.absoluteFile)
        return target
    }
    fun read(key: String, count: Int, dimensions: Int): List<FloatArray>? = try {
        val f = file(key)
        val bytes = count.toLong() * dimensions * 4
        if (bytes > maxBytes || f.length() != bytes + 112) null else {
            DataInputStream(BufferedInputStream(f.inputStream())).use { input ->
                require(input.readInt() == 0x44455631 && input.readInt() == count && input.readInt() == dimensions)
                val storedKey = ByteArray(64); input.readFully(storedKey)
                require(storedKey.toString(Charsets.US_ASCII) == key)
                val digest = MessageDigest.getInstance("SHA-256")
                val scratch = java.nio.ByteBuffer.allocate(4)
                val rows = List(count) {
                    FloatArray(dimensions) { val bits = input.readInt(); scratch.clear(); scratch.putInt(bits); digest.update(scratch.array()); Float.fromBits(bits) }
                        .also { row ->
                            require(row.all { it.isFinite() })
                            val norm = row.sumOf { it.toDouble() * it }; require(norm in 0.999..1.001)
                        }
                }
                val checksum = ByteArray(32); input.readFully(checksum)
                require(MessageDigest.isEqual(checksum, digest.digest()) && input.readInt() == 0x454e4421 && input.read() == -1)
                rows
            }
        }
    } catch (_: Exception) { null }

    fun write(key: String, rows: List<FloatArray>, dimensions: Int) = synchronized(WRITE_LOCK) {
        var temporary: File? = null
        try {
            require(rows.size.toLong() * dimensions * 4 <= maxBytes)
            val target = file(key)
            temporary = File.createTempFile("vectors-", ".tmp", directory)
            FileOutputStream(temporary).use { raw ->
                val output = DataOutputStream(BufferedOutputStream(raw))
                output.writeInt(0x44455631); output.writeInt(rows.size); output.writeInt(dimensions)
                output.write(key.toByteArray(Charsets.US_ASCII))
                val digest = MessageDigest.getInstance("SHA-256")
                val scratch = java.nio.ByteBuffer.allocate(4)
                rows.forEach { row -> require(row.size == dimensions); row.forEach { value ->
                    val bits = value.toRawBits(); output.writeInt(bits)
                    scratch.clear(); scratch.putInt(bits); digest.update(scratch.array())
                } }
                output.write(digest.digest()); output.writeInt(0x454e4421); output.flush(); raw.fd.sync()
            }
            // Dedicated private cache, at most two vector budgets (+ small headers).
            var retained = directory.listFiles().orEmpty().filter {
                it.name.matches(Regex("[0-9a-f]{64}\\.vectors")) && it.canonicalFile == it.absoluteFile && it != target
            }.sumOf { it.length() }
            val ceiling = maxBytes * 2 + 448
            directory.listFiles().orEmpty().filter {
                it.name.matches(Regex("[0-9a-f]{64}\\.vectors")) && it.canonicalFile == it.absoluteFile && it != target
            }.sortedBy { it.lastModified() }.forEach { old ->
                if (retained + temporary.length() > ceiling) {
                    val size = old.length(); if (old.delete()) retained -= size
                }
            }
            check(retained + temporary.length() <= ceiling)
            check(temporary.renameTo(target))
        } catch (_: Exception) { /* A cache failure never prevents retrieval. */ }
        finally { temporary?.delete() }
    }
    private companion object { val WRITE_LOCK = Any() }
}
