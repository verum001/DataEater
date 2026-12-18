package com.dataeater.app.ai

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

class ModelDirectoriesTest {
    private fun folders(test: (File, File, File) -> Unit) {
        val root = Files.createTempDirectory("shared-models-").toFile()
        try { test(root, File(root, "main").apply { mkdir() }, File(root, "beta").apply { mkdir() }) }
        finally { root.deleteRecursively() }
    }

    @Test fun prefersOriginalSharedFileWithoutCopyingOrDeletingLegacy() = folders { _, shared, legacy ->
        val main = File(shared, "same.litertlm").apply { writeText("main") }
        val old = File(legacy, "same.litertlm").apply { writeText("old") }
        val beta = File(legacy, "beta.litertlm").apply { writeText("beta") }
        assertEquals(listOf(beta, main), ModelDirectories.discover(shared, legacy))
        assertEquals(main, ModelDirectories.existing(main.name, shared, legacy))
        assertEquals("old", old.readText())
        // The legacy folder cannot authorize deletion from the shared folder.
        assertThrows(java.io.IOException::class.java) { ModelDeletion.delete(main, legacy) }
        assertEquals("main", main.readText())
    }

    @Test fun rejectsIncompleteUnsupportedAndEscapingFiles() = folders { root, shared, legacy ->
        File(shared, "download.litertlm.part").writeText("partial")
        File(shared, "empty.litertlm").createNewFile()
        File(shared, "other.gguf").writeText("unsupported")
        File(shared, "folder.litertlm").mkdir()
        val outside = File(root, "outside.litertlm").apply { writeText("outside") }
        Files.createSymbolicLink(File(shared, "link.litertlm").toPath(), outside.toPath())
        assertTrue(ModelDirectories.discover(shared, legacy).isEmpty())
        assertThrows(IllegalArgumentException::class.java) { ModelDirectories.existing("../outside.litertlm", shared, legacy) }
    }

    @Test fun missingSharedFolderKeepsBetaFallbackAndReviewedGguf() = folders { _, shared, legacy ->
        shared.delete()
        val qwen = File(legacy, StreamedMoeAiEngine.FILE_NAME).apply { writeText("fixture") }
        assertEquals(listOf(qwen), ModelDirectories.discover(shared, legacy))
        assertFalse(shared.exists())
    }
}
