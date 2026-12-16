package com.dataeater.app.data

import org.junit.Assert.*
import org.junit.Test
import com.dataeater.app.model.Chunk
import java.io.File
import java.util.concurrent.CancellationException

class DatabaseOpeningTest {
    private val manifest=DatabaseReader.parseManifest("""{"format":"dataeater","format_version":1,"database_id":"fixture","encryption":"none","counts":{"documents":1,"chunks":1}}""")
    private val ready=DatabaseReader.OpenedDatabase(manifest,listOf(Chunk("c","s","Warning",1,"Stop first.")),listOf(com.dataeater.app.model.SourceInfo("s","Original","",2026)),"plain.dataeater")
    private val plain=DatabaseOpening.Candidate("plain",File("plain.dataeater"));private val locked=DatabaseOpening.Candidate("locked",File("locked.dataeater"))
    private val status=DatabaseLock.Status.Locked(manifest.copy(encryption="aes-256-gcm"),"aes-256-gcm")
    private fun open(selected:String,multiple:Set<String> = emptySet(),unlock:(File,DatabaseLock.Status.Locked)->DatabaseReader.OpenedDatabase? = {_,_->null},read:(File)->DatabaseReader.OpenedDatabase = {ready},checkpoint:()->Unit = {})=
        DatabaseOpening.open(selected,listOf(plain,locked),multiple,unlock,inspect={if(it==plain.file)DatabaseLock.Status.Open(manifest) else status},read=read,checkpoint=checkpoint)
    @Test fun emptyAndMissingSelectionsNeverChooseFallback() {
        assertEquals(DatabaseOpening.Result.Empty,open(""));assertEquals(DatabaseOpening.Result.Empty,open(DatabaseChoice.ALL))
        assertThrows(IllegalStateException::class.java) { open("missing") }
    }
    @Test fun plainAndRememberedLockedOpenOrRequestUnlock() {
        assertSame(ready,(open("plain") as DatabaseOpening.Result.Ready).database)
        assertEquals(status,(open("locked") as DatabaseOpening.Result.Locked).status)
        assertSame(ready,(open("locked",unlock={_,_->ready}) as DatabaseOpening.Result.Ready).database)
    }
    @Test fun collectionExclusionsAndSourceNamespaceStayExplicit() {
        val db=(open(DatabaseChoice.ALL,setOf("plain","locked","missing")) as DatabaseOpening.Result.Ready).database
        assertEquals("0:c",db.chunks.single().id);assertTrue(db.manifest.description.contains("locked"));assertTrue(db.manifest.description.contains("missing"))
        assertThrows(DatabaseReader.DataEaterException::class.java) { open(DatabaseChoice.ALL,setOf("locked")) }
    }
    @Test fun integrityRefusalIsNotDowngradedToLockedOrPartialCollection() {
        assertThrows(DatabaseReader.IntegrityException::class.java) { open(DatabaseChoice.ALL,setOf("plain","locked"),unlock={_,_->throw DatabaseReader.IntegrityException("changed")}) }
    }
    @Test fun cancellationAfterFirstReadStopsBeforeNextPackOrPublication() {
        var reads=0;var checks=0
        assertThrows(CancellationException::class.java) { open(DatabaseChoice.ALL,setOf("plain","locked"),read={reads++;ready},checkpoint={if(++checks==3)throw CancellationException("cancelled")}) }
        assertEquals(1,reads)
    }
    @Test fun existingAggregatePassageLimitRejectsRatherThanPartiallyOpening() {
        val tooMany=ready.copy(chunks=List(100001) { ready.chunks.single() })
        assertThrows(DatabaseReader.DataEaterException::class.java) { open(DatabaseChoice.ALL,setOf("plain"),read={tooMany}) }
    }
}
