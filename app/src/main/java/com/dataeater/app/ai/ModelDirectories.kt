package com.dataeater.app.ai

import java.io.File

/** Prefer shared weights when scanning multiple folders. */
object ModelDirectories {
    fun discover(shared: File, legacy: File): List<File> =
        listOf(shared, legacy).distinct().flatMap { directory ->
            directory.listFiles().orEmpty().filter { file ->
                file.isFile && file.canRead() && file.length() > 0 &&
                    (file.name.endsWith(".litertlm") || MoeModel.find(file.name) != null ||
                        (Gguf.custom(file) && file.length() >= 24 && file.name.none { it.isISOControl() })) &&
                    runCatching { file.canonicalFile.parentFile == directory.canonicalFile }.getOrDefault(false)
            }.sortedBy { it.name }
        }.distinctBy { it.name }.sortedBy { it.name }

    fun existing(name: String, shared: File, legacy: File): File? {
        require(File(name).name == name)
        return discover(shared, legacy).firstOrNull { it.name == name }
    }
}
