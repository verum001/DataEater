package com.dataeater.app.actions

import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

class FileSorterRootTest {
    @Test fun selectedLocalSubfolderResolvesButRootTraversalLinksAndOtherVolumesFail() {
        val root=Files.createTempDirectory("sorter-root").toFile()
        try {
            val custom=java.io.File(root,"Documents/My files").apply { mkdirs() }
            assertEquals(custom,FileSorterRoot.resolve(root,"primary:Documents/My files"))
            for(id in listOf("primary:","primary:../elsewhere","primary:/Documents","primary:Documents/../Documents","secondary:Documents","primary:Android/data","primary:Missing")) {
                try { FileSorterRoot.resolve(root,id);fail("Accepted invalid selected root") } catch(_:IllegalArgumentException) {}
            }
            Files.createSymbolicLink(java.io.File(root,"Linked").toPath(),custom.toPath())
            try { FileSorterRoot.resolve(root,"primary:Linked");fail("Accepted linked root") } catch(_:IllegalArgumentException) {}
        } finally { root.walkBottomUp().forEach { it.delete() } }
    }
}
