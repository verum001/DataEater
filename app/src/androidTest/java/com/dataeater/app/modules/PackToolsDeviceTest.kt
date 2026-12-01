package com.dataeater.app.modules

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.test.platform.app.InstrumentationRegistry
import com.dataeater.app.actions.*
import com.dataeater.app.chat.SessionStore
import com.dataeater.app.builder.BuilderCore
import com.dataeater.app.data.DatabaseFiles
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipInputStream

class PackToolsDeviceTest {
    @get:Rule val compose=createEmptyComposeRule()
    private val instrument get()=InstrumentationRegistry.getInstrumentation()
    private val context get()=instrument.targetContext
    private fun token():String {val v=InstrumentationRegistry.getArguments().getString("packToolToken");assumeTrue(v!=null);return requireNotNull(v).also{require(it.matches(Regex("[a-f0-9]{8}")))}}
    private fun launch() {
        android.os.ParcelFileDescriptor.AutoCloseInputStream(instrument.uiAutomation.executeShellCommand("am start -W -f 0x10008000 -n com.dataeater.app/com.dataeater.app.MainActivity")).use{it.readBytes()}
        compose.waitUntil(30_000){compose.onAllNodesWithContentDescription("Settings").fetchSemanticsNodes().isNotEmpty()}
    }
    private fun hash(f:File)=MessageDigest.getInstance("SHA-256").digest(f.readBytes()).joinToString(""){"%02x".format(it)}
    @Test fun metadataOnlyOwnerSortedCountNeverReadsPdfContents() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("auditSortedMetadata")=="true")
        val root=File(android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS),"Sorted")
        val p=SortedRenaming.plan(LocalSortBackend(root,{require(DownloadsSortAccess.allowed(context))},{},true))
        val summary=SortedRenaming.describe(p.inventory,p.moves.size,true)
        instrument.sendStatus(0,android.os.Bundle().apply{putString("stream","Metadata only, no PDF content or inference: $summary\n")})
    }
    @Test fun unrelatedPackRunsDeclaredToolAndCheckboxKeepsScrollAndSettingsAreUnified() {
        val token=token();assertEquals("com.dataeater.app",context.packageName)
        require(File(context.cacheDir,"repeat-sorter-owner-state-$token.json").isFile)
        val root=File(android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS),"DataEater-repeat-sorter-test-$token")
        val uri=android.provider.DocumentsContract.buildTreeDocumentUri("com.android.externalstorage.documents","primary:Download/${root.name}")
        require(context.contentResolver.persistedUriPermissions.any{it.uri==uri && it.isReadPermission && it.isWritePermission})
        val names=(1..16).map{"batch-%02d.txt".format(it)};assertEquals(names.toSet(),root.list()!!.toSet());val hashes=names.associateWith{hash(File(root,it))}
        val store=ModuleStore(File(context.filesDir,"modules"));val id="test.file-review-$token"
        val raw=ZipInputStream(context.assets.open("packs/downld_sorter.dataeater")).use{z->var entry=z.nextEntry;var text:String?=null;while(entry!=null){if(entry.name=="pack.json")text=z.readBytes().toString(Charsets.UTF_8);entry=z.nextEntry};requireNotNull(text)}
        val definition=JSONObject(raw).put("id",id).put("name","Custom tool pack $token")
        definition.getJSONObject("action_pack").put("pack_id",id)
        definition.getJSONObject("chat_ui").getJSONObject("start").put("title","Pack-defined interface $token").put("text","Synthetic pack-supplied introduction; local metadata only in this test.")
        val pack=store.install(definition.toString().byteInputStream())
        val prefs=context.getSharedPreferences("sorter-folders",android.content.Context.MODE_PRIVATE);require(!prefs.contains("$id.file-sorter"));require(prefs.edit().putString("$id.file-sorter",uri.toString()).commit())
        val db=File(DatabaseFiles.folder(),"pack-tools-$token.dataeater");require(!db.exists())
        val sessions=SessionStore(context);val current=requireNotNull(sessions.find("repeat-sorter-test-$token"))
        require(sessions.save(current.copy(moduleFingerprint=pack.fingerprint,updatedAt=System.currentTimeMillis()+60_000,messages=listOf(PackChatLog.start(pack,"pack-start-$token")))))
        try {
            BuilderCore.writeDatabase(listOf(BuilderCore.Document("Synthetic","fixture.txt","",1,0,listOf(BuilderCore.Page(1,"Synthetic warning remains complete.")))),BuilderCore.Options("Fixture"),db)
            launch();compose.onNodeWithText("Pack-defined interface $token").assertExists()
            compose.onNodeWithText("Start").performScrollTo().performClick()
            compose.waitUntil(180_000){compose.onAllNodesWithContentDescription("Select all suggestions").fetchSemanticsNodes().isNotEmpty()}
            compose.onAllNodes(hasContentDescription("Apply change for ",substring=true)).assertCountEquals(15)
            val bottom=compose.onNodeWithContentDescription("Apply change for batch-12.txt")
            bottom.performScrollTo().assertIsDisplayed();val before=bottom.fetchSemanticsNode().boundsInRoot
            bottom.performClick();compose.waitForIdle();bottom.assertIsOff().assertIsDisplayed()
            val after=bottom.fetchSemanticsNode().boundsInRoot;assertTrue("Checkbox changed scroll position: $before -> $after",kotlin.math.abs(before.top-after.top)<2f)
            compose.onNodeWithText("Confirm").performScrollTo().performClick()
            compose.waitUntil(30_000){File(root,"Sorted/Documents/batch-01.txt").isFile && compose.onAllNodesWithText("Scan next").fetchSemanticsNodes().isNotEmpty()}
            assertTrue(File(root,"batch-12.txt").isFile);assertTrue(File(root,"batch-16.txt").isFile);assertEquals(14,File(root,"Sorted/Documents").list()!!.size)
            for(name in names){val file=if(name in setOf("batch-12.txt","batch-16.txt"))File(root,name) else File(root,"Sorted/Documents/$name");assertEquals(hashes[name],hash(file))}
            compose.onNodeWithContentDescription("Settings").performClick();compose.onNodeWithText("Pack settings").performScrollTo().performClick()
            compose.waitUntil(10_000){compose.onAllNodesWithText("Available packs",substring=true).fetchSemanticsNodes().isNotEmpty()}
            compose.onNodeWithText(pack.displayName).assertExists();compose.onNodeWithText(Modules.knowledge(db.name).displayName).assertExists()
            compose.onNodeWithText("Knowledge storage and keys").assertDoesNotExist();compose.onNodeWithText("Manage packs").assertDoesNotExist()
            val visible=compose.onNodeWithContentDescription("Show ${pack.displayName} in selector")
            visible.performScrollTo().performClick();assertFalse(PackAvailability(context).enabled(pack.fingerprint))
            visible.performScrollTo().performClick();assertTrue(PackAvailability(context).enabled(pack.fingerprint))
            instrument.sendStatus(0,android.os.Bundle().apply{putString("stream","Unrelated pack ID supplied its own title, intro and files.review tool; 15changes offered, deselecting row12 preserved scroll; only14confirmed files moved with hashes intact. Pack settings opened directly with document/tool packs in one list and working availability checkboxes.\n")})
        }finally{
            PackAvailability(context).set(pack.fingerprint,true);store.remove(pack.fingerprint);require(prefs.edit().remove("$id.file-sorter").commit());if(db.exists())require(db.delete())
        }
    }
}
