package com.dataeater.app.modules

import com.dataeater.app.builder.BuilderCore
import com.dataeater.app.data.DatabaseReader
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

class PackImportTest {
    private fun document(out:File)=BuilderCore.writeDatabase(listOf(BuilderCore.Document("Synthetic","fixture.txt","",1,0,listOf(BuilderCore.Page(1,"Synthetic warning remains complete.")))),BuilderCore.Options("Fixture"),out)
    @Test fun oneImporterAcceptsDocumentAndToolPacksWithoutReplacingExistingFiles() {
        val dir=Files.createTempDirectory("pack-import").toFile()
        try {
            val source=File(dir,"source.dataeater");document(source);val target=File(dir,"visible");val store=ModuleStore(File(dir,"private"))
            val d=source.inputStream().use{PackImport.install(it,"fixture.dataeater",target,store)};assertNotNull(d.database)
            assertTrue(DatabaseReader.openFile(File(target,"fixture.dataeater")).chunks.isNotEmpty())
            val old=File(target,"fixture.dataeater").readBytes()
            try{source.inputStream().use{PackImport.install(it,"fixture.dataeater",target,store)};fail("Replaced file")}catch(_:IllegalArgumentException){}
            assertArrayEquals(old,File(target,"fixture.dataeater").readBytes())
            val p=File("src/main/assets/packs/downld_sorter.dataeater").inputStream().use{PackImport.install(it,"tools.dataeater",target,store)}
            assertNotNull(p.ui!!.fileReview);assertEquals(listOf(p),store.all());assertEquals(setOf("fixture.dataeater"),target.list()!!.toSet())
        }finally{dir.deleteRecursively()}
    }
    @Test fun damagedDocumentAndTraversalNeverLeaveAnInstalledFile() {
        val dir=Files.createTempDirectory("pack-import").toFile()
        try {
            val target=File(dir,"visible");val store=ModuleStore(File(dir,"private"));val source=File(dir,"source.dataeater");document(source)
            try{source.inputStream().use{PackImport.install(it,"../escape.dataeater",target,store)};fail("Traversal imported")}catch(_:IllegalArgumentException){}
            try{byteArrayOf(0x50,0x4b,1,2).inputStream().use{PackImport.install(it,"broken.dataeater",target,store)};fail("Damage imported")}catch(_:Exception){}
            assertTrue(target.list()!!.isEmpty())
        }finally{dir.deleteRecursively()}
    }
}
