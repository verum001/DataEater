package com.dataeater.app.ai

import android.content.Context
import java.io.File

object LocalEngineFactory {
    internal fun cacheEnabled(context: Context) =
        context.getSharedPreferences("moe", Context.MODE_PRIVATE).getBoolean("cache", false)

    internal fun enableCache(context: Context, enabled: Boolean) {
        context.getSharedPreferences("moe", Context.MODE_PRIVATE).edit().putBoolean("cache", enabled).apply()
    }

    fun create(context: Context, file: File, preferGpu: Boolean): LocalAiEngine =
        createReviewed(context, file, preferGpu, null)

    internal fun createReviewed(context: Context, file: File, preferGpu: Boolean, approvedDigest: String?): LocalAiEngine =
        if (Gguf.custom(file)) StreamedMoeAiEngine(context.applicationContext, file, MoeProfile.ADAPTIVE, approvedDigest)
        else if (StreamedMoeAiEngine.isModel(file)) StreamedMoeAiEngine(context.applicationContext, file,
            requireNotNull(MoeModel.find(file.name)).let { model ->
                model.select(model == MoeModel.LFM2 || cacheEnabled(context), DeviceMemory.read(context))
            })
        else {
            require(file.name.endsWith(ModelFiles.MODEL_EXTENSION)) { "Unsupported model format." }
            LiteRtAiEngine(file, context.cacheDir, preferGpu)
        }
}
fun LocalAiEngine.backendLabel(): String = when(this) {
    is LiteRtAiEngine -> backendInUse
    is StreamedMoeAiEngine -> backendInUse
    is OpenRouterAiEngine -> "Online"
    else -> "Local"
}
