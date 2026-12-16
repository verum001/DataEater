package com.dataeater.app.ui

import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.dataeater.app.actions.*
import com.dataeater.app.ai.*
import com.dataeater.app.modules.Modules
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File
import com.dataeater.app.MainActivity
import com.dataeater.app.chat.Session
import com.dataeater.app.chat.SessionStore
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.ZipInputStream
import org.json.JSONObject

/** UI fixtures replace the target activity content only after selecting a disposable empty chat. */

class ReliabilityUiDeviceTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private fun hash(file:File)=MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString(""){"%02x".format(it)}
    private inner class Host(val activity:MainActivity,val id:String,val original:Map<File,String>):java.io.Closeable {
        fun onActivity(action:(MainActivity)->Unit) { instrumentation.runOnMainSync { action(activity) } }
        override fun close() {
            instrumentation.runOnMainSync { activity.finish() }
            require(SessionStore(context).delete(id))
            original.forEach{(file,digest)->assertEquals("An existing conversation changed",digest,hash(file))}
        }
    }
    private fun activity():Host {
        assertEquals("com.dataeater.app",context.packageName)
        val original=File(context.filesDir,"sessions").listFiles().orEmpty().filter{it.isFile && it.extension=="json"}.associateWith(::hash)
        val id="reliability-host-${UUID.randomUUID()}";val sessions=SessionStore(context)
        require(sessions.save(Session(id,"Reliability test fixture",useDatabase=false,updatedAt=Long.MAX_VALUE/2)))
        val monitor=instrumentation.addMonitor(MainActivity::class.java.name,null,false)
        try {
            android.os.ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(
                "am start -W -f 0x10008000 -n com.dataeater.app/com.dataeater.app.MainActivity")).use{it.readBytes()}
            val activity=instrumentation.waitForMonitorWithTimeout(monitor,10000) as? MainActivity
                ?: error("DataEater activity did not launch")
            return Host(activity,id,original)
        } catch(problem:Throwable) { sessions.delete(id);throw problem }
        finally { instrumentation.removeMonitor(monitor) }
    }

    @Test fun cleanupInterruptedOwnedUiFixtures() {
        assertEquals("com.dataeater.app",context.packageName)
        val store=SessionStore(context)
        val owned=store.all().filter{it.id.matches(Regex("reliability-host-[a-f0-9-]{36}")) && it.title=="Reliability test fixture" && it.messages.isEmpty() && it.moduleFingerprint==null}
        owned.forEach{require(store.delete(it.id))}
        context.cacheDir.listFiles().orEmpty().filter{it.isDirectory && it.name.matches(Regex("journal-ui-[a-f0-9-]{36}"))}.forEach { root ->
            val files=root.walkTopDown().filter{it.isFile}.toList()
            require(files.all{it.name=="synthetic.txt" && it.readText()=="Only invented test bytes"})
            val session=FileReviewSession(context.filesDir,root.name)
            if(session.operations.parentFile!!.exists())require(session.operations.parentFile!!.deleteRecursively())
            require(root.deleteRecursively())
        }
        assertTrue(store.all().none{it.id in owned.map{it.id}})
    }

    @Test fun recoveredResultsExposeDetailsAndUndoNeedsSeparateConfirmation() {
        assertEquals("com.dataeater.app", context.packageName)
        context.cacheDir.listFiles().orEmpty().filter {
            it.isDirectory && it.name.matches(Regex("journal-ui-[a-f0-9-]{36}")) && it.list()?.isEmpty()==true
        }.forEach{require(it.delete())}
        val token=UUID.randomUUID().toString();val id="journal-ui-$token"
        val root=File(context.cacheDir,id);require(!root.exists() && root.mkdir())
        val session=FileReviewSession(context.filesDir,id)
        var scenario:Host?=null
        try {
            scenario=activity()
            File(root,"synthetic.txt").writeText("Only invented test bytes")
            val io=LocalSortBackend(root,{},{});val node=io.children(io.root).single()
            val moves=listOf(SortedExecution.Move(node,"Documents"))
            val ledger=SorterBatchMemory(session.progress,"default-downloads");ledger.observe(moves)
            val journal=AndroidSortJournal.open(session,"default-downloads")
            val plan=RepeatSortPlanning.Plan(RepeatSortPlanning.inventory(io.root,io),moves,emptyMap(),0,1)
            assertNull(RecordedSortExecution.run(plan,io,journal,ledger,{}, {_,_->}).problem)
            val raw=ZipInputStream(context.assets.open("packs/downld_sorter.dataeater")).use{zip->
                var entry=zip.nextEntry;var text:String?=null
                while(entry!=null){if(entry.name=="pack.json")text=zip.readBytes().toString(Charsets.UTF_8);entry=zip.nextEntry}
                requireNotNull(text)
            }
            val packId="test.journal-ui-$token"
            val definition=JSONObject(raw).put("id",packId).apply{getJSONObject("action_pack").put("pack_id",packId)}
            val pack=Modules.parse(definition.toString())
            scenario.onActivity { activity -> activity.setContent {
                MaterialTheme { Surface {
                    ActionPackRuntime(null,pack,sessionId=id,onMessage={_,_->true},onBusyChanged={}) { binding ->
                        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) { binding.widgets() }
                    }
                } }
            } }
            compose.waitUntil(15000){compose.onAllNodesWithText("Last operation").fetchSemanticsNodes().isNotEmpty()}
            compose.onNodeWithText("Operation details").performScrollTo().performClick()
            compose.onNodeWithText("synthetic.txt: Changed").assertExists()
            instrumentation.uiAutomation.takeScreenshot().let { bitmap ->
                try { java.io.FileOutputStream(File(context.externalCacheDir ?: context.cacheDir,"A05-recovery-details.png")).use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it) } }
                finally { bitmap.recycle() }
            }
            val toggle=compose.onNodeWithText("Hide details");toggle.performScrollTo()
            val before=toggle.fetchSemanticsNode().boundsInRoot.top
            toggle.performClick();compose.waitForIdle()
            val after=compose.onNodeWithText("Operation details").fetchSemanticsNode().boundsInRoot.top
            assertEquals(before,after,2f)
            compose.onNodeWithText("Undo last batch").performScrollTo().performClick()
            compose.onNodeWithText("Undo last batch?").assertExists()
            compose.onNodeWithText("Confirm undo").assertExists()
            assertTrue(File(root,"Sorted/Documents/synthetic.txt").isFile)
            compose.onNodeWithText("Cancel").performClick()
            assertEquals("done",journal.last()!!.steps.single().state)
            assertEquals("Only invented test bytes",File(root,"Sorted/Documents/synthetic.txt").readText())
        } finally {
            scenario?.close()
            require(root.deleteRecursively())
            val owned=session.operations.parentFile!!
            require(owned.name.matches(Regex("[a-f0-9]{64}")))
            if(owned.exists())require(owned.deleteRecursively())
        }
    }

    @Test fun modelCatalogueExplainsEstimatesAndUsesAccessibleDisclosures() {
        val scenario=activity()
        try {
            scenario.onActivity { activity -> activity.setContent { MaterialTheme {
                ModelDownloadDialog(ModelDownloadUiState(emptyList(),ModelDownloads.State(),
                    DeviceMemory.Info(12000,5000,false),false,true,{}, {}, {},null),{})
            } } }
            compose.waitUntil(15000){compose.onAllNodesWithText("Recommended").fetchSemanticsNodes().isNotEmpty()}
            compose.onNodeWithContentDescription("Filter models by RAM estimate").performScrollTo().assertIsOff()
            compose.onNodeWithText("RAM: 5000 MB available of 12000 MB when opened. Estimates do not verify compatibility.").assertExists()
            compose.onAllNodesWithText("Show description")[0].performScrollTo().performClick()
            compose.onNodeWithText("Hide description").assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription,"Expanded"))
            compose.onNode(hasText("RAM estimate: model file plus",substring=true)).assertExists()
            compose.onNodeWithText("Done").assertExists()
            instrumentation.uiAutomation.takeScreenshot().let { bitmap ->
                try { java.io.FileOutputStream(File(context.externalCacheDir ?: context.cacheDir,"A05-model-guidance.png")).use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it) } }
                finally { bitmap.recycle() }
            }
        } finally { scenario.close() }
    }
}
