package com.dataeater.app.ai

/** Built-in profiles pin the exact bytes of reviewed models. */
internal enum class MoeModel(
    val filename: String, val bytes: Long, val sha256: String, val arch: String, val routed: Int,
    val baseline: MoeProfile
) {
    QWEN4(StreamedMoeAiEngine.FILE_NAME, StreamedMoeAiEngine.FILE_BYTES, StreamedMoeAiEngine.FILE_SHA256,
        "qwen4exp", 8, MoeProfile.BASELINE),
    LFM2("LFM2-8B-A1B-Q4_K_M.gguf", 5044779712L,
        "d2185b22630fc68043dac7182f12e86e5ad14990229a90b6c9ad3f4421ddaf82",
        "lfm2moe", 4, MoeProfile.LFM_STREAM);

    companion object {
        fun find(name: String) = entries.firstOrNull { it.filename == name }
    }

    fun select(cache: Boolean, info: DeviceMemory.Info): MoeProfile = when (this) {
        QWEN4 -> MoeProfile.select(cache, info)
        LFM2 -> if (cache && !info.isLowMemory && info.availableMegabytes >= MoeProfile.LFM_AUTO.minimumMiB)
            MoeProfile.LFM_AUTO else baseline
    }

    fun checkRouting(architecture: String, experts: Int) {
        check(architecture == arch && experts == routed) { "Unexpected model architecture or expert count." }
    }
}
