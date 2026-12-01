package com.dataeater.app.actions

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files

class LocalSortBackendTest {
    @get:Rule val temporary = TemporaryFolder()
    private fun backend() = LocalSortBackend(temporary.root, {}, {})
    @Test fun movesRootFilesIntoSortedCategoriesAndReusesThem() {
        val io=backend();val root=temporary.root
        java.io.File(root,"one.pdf").writeText("first")
        java.io.File(root,"Sorted/Documents").mkdirs();java.io.File(root,"Sorted/Documents/existing.pdf").writeText("old")
        val source=io.children(io.root).single{it.name=="one.pdf"}
        val result=SortedExecution.run(io.root,listOf(SortedExecution.Move(source,"Documents")),io)
        assertNull(result.problem);assertEquals(1,result.moved.size)
        assertEquals("first",java.io.File(root,"Sorted/Documents/one.pdf").readText())
        assertEquals("old",java.io.File(root,"Sorted/Documents/existing.pdf").readText())
        assertNull(io.child(io.root,source.id))
        assertFalse(java.io.File(root,"Sorted/Sorted").exists())
    }
    @Test fun filenameConflictIsPreserved() {
        val io=backend();java.io.File(temporary.root,"one.pdf").writeText("new")
        java.io.File(temporary.root,"Sorted/Documents").mkdirs();java.io.File(temporary.root,"Sorted/Documents/ONE.PDF").writeText("old")
        val source=io.children(io.root).single{it.name=="one.pdf"}
        val result=SortedExecution.run(io.root,listOf(SortedExecution.Move(source,"Documents")),io)
        assertEquals(1,result.skipped.size);assertEquals("new",java.io.File(temporary.root,"one.pdf").readText())
        assertEquals("old",java.io.File(temporary.root,"Sorted/Documents/ONE.PDF").readText())
    }
    @Test fun outsidePathsAndOtherDirectoryContentsAreRejected() {
        val io=backend();val outside=temporary.newFolder("Other")
        for (id in listOf(outside.path,java.io.File(temporary.root,"../elsewhere").path,temporary.root.parent)) {
            try {io.children(id);fail("Unexpected directory accepted")}catch(_:IllegalArgumentException){}
        }
    }
    @Test fun sourceSymlinksAreRejected() {
        val outside=Files.createTempFile("outside-sort-test",".pdf")
        try {
            Files.createSymbolicLink(temporary.root.toPath().resolve("linked.pdf"),outside)
            try {backend().children(temporary.root.path);fail("Linked source accepted")}catch(_:IllegalArgumentException){}
        } finally {Files.delete(outside)}
    }
    @Test fun linkedDestinationCannotEscapeRoot() {
        val outside=Files.createTempDirectory("outside-sort-destination")
        try {
            Files.createSymbolicLink(temporary.root.toPath().resolve("Sorted"),outside)
            try {backend().children(java.io.File(temporary.root,"Sorted").path);fail("Linked destination accepted")}catch(_:IllegalArgumentException){}
        } finally {Files.delete(outside)}
    }
    @Test fun permissionRevocationStopsOperations() {
        var allowed=true;val io=LocalSortBackend(temporary.root,{if(!allowed)throw SecurityException()},{});allowed=false
        try {io.children(io.root);fail("Revoked access accepted")}catch(_:SecurityException){}
    }
    @Test fun reviewedPdfCanBeRenamedAndMovedWithEvidenceAndNoOverwrite() {
        val io=backend();val source=java.io.File(temporary.root,"34545.pdf");source.writeText("synthetic PDF bytes")
        val node=io.children(io.root).single();val hash=java.security.MessageDigest.getInstance("SHA-256").digest(source.readBytes()).joinToString(""){"%02x".format(it)}
        val result=SortedExecution.run(io.root,listOf(SortedExecution.Move(node,"Manuals","Isuzu Trooper Manual.pdf",hash)),io)
        assertNull(result.problem);assertEquals("synthetic PDF bytes",java.io.File(temporary.root,"Sorted/Manuals/Isuzu Trooper Manual.pdf").readText());assertFalse(source.exists())
    }
    @Test fun changedPdfBytesWithSameSizeAndDateRejectBeforeCreatingDestinations() {
        val io=backend();val source=java.io.File(temporary.root,"34545.pdf");source.writeText("before")
        val node=io.children(io.root).single();val hash=java.security.MessageDigest.getInstance("SHA-256").digest(source.readBytes()).joinToString(""){"%02x".format(it)}
        source.writeText("after!");require(source.setLastModified(node.modified))
        val result=SortedExecution.run(io.root,listOf(SortedExecution.Move(node,"Manuals","Isuzu Trooper Manual.pdf",hash)),io)
        assertNotNull(result.problem);assertTrue(result.moved.isEmpty());assertTrue(source.exists());assertFalse(java.io.File(temporary.root,"Sorted").exists())
    }
}
