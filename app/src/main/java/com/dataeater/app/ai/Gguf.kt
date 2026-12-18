package com.dataeater.app.ai

import android.content.Context
import org.json.JSONObject
import java.io.DataInputStream
import java.io.File

/** A digest identifies a file. Only the owner can establish trust in an unfamiliar publisher. */
internal class GgufReviewRequired(val digest: String) : IllegalStateException("Verify this GGUF before loading.")

internal object Gguf {
    fun custom(file: File) = file.extension.equals("gguf", true) && MoeModel.find(file.name) == null
    fun displayName(file: File) = if (custom(file)) file.name else file.nameWithoutExtension

    // Cheap sanity check before hashing or starting the backend. The native planner
    // must independently validate the layout, tokenizer and CPU placement.
    fun checkHeader(file: File) {
        val size = file.length()
        require(file.isFile && size >= 24 && file.name.none { it.isISOControl() }) { "Invalid GGUF file." }
        DataInputStream(file.inputStream().buffered()).use { input ->
            require(input.readInt() == 0x47475546 && Integer.reverseBytes(input.readInt()) in 2..3) {
                "Expected a GGUF v2 or v3 file. Renaming a SafeTensors file cannot convert it."
            }
            val tensors = java.lang.Long.reverseBytes(input.readLong())
            val fields = java.lang.Long.reverseBytes(input.readLong())
            require(tensors in 1..minOf(size / 24, 1_000_000L) && fields in 1..minOf(size / 12, 100_000L)) {
                "Missing or unreasonable GGUF tensor or metadata count."
            }
        }
    }

    private fun pins(context: Context) = context.getSharedPreferences("gguf-trust", Context.MODE_PRIVATE)
    fun trusted(context: Context, file: File) = pins(context).getString(file.name, null)
    fun remember(context: Context, file: File, digest: String) {
        require(custom(file) && digest.matches(Regex("[0-9a-f]{64}")))
        pins(context).edit().putString(file.name, digest).apply()
    }

    data class Plan(val arch: String, val routed: Int, val mode: String, val cache: Int) {
        fun verifyReady(event: JSONObject) {
            check(event.getString("arch") == arch && event.getInt("expertsPerLayer") == routed &&
                event.getInt("microbatch") == 64 && event.getInt("cacheMiB") == cache) {
                "GGUF routing changed during loading."
            }
        }
    }

    fun plan(event: JSONObject, limit: Int): Plan {
        val budget = event.getInt("budgetMiB")
        val cache = event.getInt("cacheMiB")
        val mode = event.getString("mode")
        val arch = event.getString("arch")
        val routed = event.getInt("routed")
        val experts = event.getInt("experts")
        check(arch.matches(Regex("[A-Za-z0-9_.-]{1,80}")) && budget in 2048..limit &&
            event.getInt("estimatedWithReserveMiB") in 1536..budget &&
            event.getInt("context") == MoeProtocol.CONTEXT && event.getInt("microbatch") == 64 &&
            (experts == 0 && routed == 0 || experts >= 2 && routed in 1..experts) &&
            when (mode) {
                "resident" -> cache == 0
                "stream" -> routed > 0 && cache == 0
                "cached" -> routed > 0 && cache in 1500..minOf(3072, budget - 1536)
                else -> false
            }) { "Unexpected GGUF memory plan." }
        return Plan(arch, routed, mode, cache)
    }
}
