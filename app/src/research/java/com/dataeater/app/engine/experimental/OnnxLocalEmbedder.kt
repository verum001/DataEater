package com.dataeater.app.engine.experimental

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import kotlin.math.tanh

/** Optional research-build CPU adapter. Model files must be prepared explicitly; no network code. */
class OnnxLocalEmbedder(directory: File, expectedIdentity: String) : HybridSearchEngine.LocalEmbedder, AutoCloseable {
    private val manifest = File(directory, "embedding.json").also { require(it.length() in 1..16_384) }.readText()
        .also { require(sha(it.toByteArray()) == expectedIdentity) }
    override val identity = sha(manifest.toByteArray())
    private val config = JSONObject(manifest)
    override val dimensions = config.getInt("dimensions")
    private val maximum = config.getInt("maxTokens")
    private val tokenWidth = config.getInt("hiddenSize")
    private val environment = OrtEnvironment.getEnvironment()
    private val tokenizer: WordPiece
    private val dense: FloatArray?
    private val session: OrtSession

    init {
        require(identity == expectedIdentity && expectedIdentity.matches(Regex("[0-9a-f]{64}")))
        require(dimensions in 1..1024 && tokenWidth in 1..1024 && maximum in 4..512)
        fun checked(name: String, max: Long): File {
            val file = File(directory, name)
            require(file.canonicalFile == file.absoluteFile && file.isFile && file.length() in 1..max)
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input -> val b = ByteArray(65536); while (true) { val n = input.read(b); if (n < 0) break; digest.update(b, 0, n) } }
            require(hex(digest.digest()) == config.getJSONObject("files").getString(name))
            return file
        }
        val vocab = checked("vocab.txt", 4L * 1024 * 1024).readLines()
        require(vocab.size in 100..300_000 && vocab.toSet().size == vocab.size)
        tokenizer = WordPiece(vocab, config.getBoolean("lowercase"))
        dense = if (config.getJSONObject("files").has("dense.bin")) {
            val bytes = checked("dense.bin", 8L * 1024 * 1024).readBytes()
            require(bytes.size.toLong() == (dimensions.toLong() * tokenWidth + dimensions) * 4)
            val floats = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
            FloatArray(floats.remaining()).also { floats.get(it); require(it.all { v -> v.isFinite() }) }
        } else null
        require(dense != null || dimensions == tokenWidth)
        val model = checked("model.onnx", 256L * 1024 * 1024)
        OrtSession.SessionOptions().use { options ->
            options.setIntraOpNumThreads(2); options.setInterOpNumThreads(1)
            session = environment.createSession(model.absolutePath, options)
        }
    }

    @Synchronized override fun embed(text: String): FloatArray {
        val tokens = tokenizer.tokens(text)
        val width = maximum - 2
        // Complete, disjoint token windows: never silently truncate a source passage.
        require(tokens.size <= width * 16)
        val windows = if (tokens.isEmpty()) listOf(emptyList()) else tokens.chunked(width)
        val pooled = DoubleArray(tokenWidth)
        var total = 0
        for (window in windows) {
            if (Thread.currentThread().isInterrupted) throw InterruptedException("Embedding cancelled")
            val ids = longArrayOf(tokenizer.start) + window.toLongArray() + tokenizer.end
            val inputs = linkedMapOf<String, OnnxTensor>()
            try {
                inputs["input_ids"] = OnnxTensor.createTensor(environment, arrayOf(ids))
                inputs["attention_mask"] = OnnxTensor.createTensor(environment, arrayOf(LongArray(ids.size) { 1L }))
                if ("token_type_ids" in session.inputNames) inputs["token_type_ids"] = OnnxTensor.createTensor(environment, arrayOf(LongArray(ids.size)))
                session.run(inputs).use { output ->
                    @Suppress("UNCHECKED_CAST")
                    val hidden = output[0].value as Array<Array<FloatArray>>
                    require(hidden.size == 1 && hidden[0].size == ids.size)
                    hidden[0].forEach { row -> require(row.size == tokenWidth); for (j in row.indices) pooled[j] += row[j] }
                    total += ids.size
                }
            } finally { inputs.values.forEach { it.close() } }
        }
        val mean = DoubleArray(tokenWidth) { pooled[it] / total }
        val result = if (dense == null) FloatArray(dimensions) { mean[it].toFloat() } else FloatArray(dimensions) { out ->
            var value = dense[dimensions * tokenWidth + out].toDouble()
            for (j in 0 until tokenWidth) value += dense[out * tokenWidth + j] * mean[j]
            tanh(value).toFloat()
        }
        return HybridSearchEngine.normalized(result, dimensions)
    }
    override fun close() { session.close() }
    companion object {
        private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }
        private fun sha(bytes: ByteArray) = hex(MessageDigest.getInstance("SHA-256").digest(bytes))
    }
}
