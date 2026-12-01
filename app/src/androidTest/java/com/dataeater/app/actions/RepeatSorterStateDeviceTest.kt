package com.dataeater.app.actions

import androidx.test.platform.app.InstrumentationRegistry
import com.dataeater.app.chat.Session
import com.dataeater.app.chat.SessionStore
import com.dataeater.app.data.DatabaseChoice
import com.dataeater.app.modules.ModuleStore
import org.json.JSONObject
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/** Opt-in test state is isolated and restored. Never redirects an owner's session or folder grant. */
class RepeatSorterStateDeviceTest {
    @Test fun rememberedScopeProbe() {
        val instrument=InstrumentationRegistry.getInstrumentation();val context=instrument.targetContext
        assertEquals("com.dataeater.app",context.packageName)
        val args=InstrumentationRegistry.getArguments();val phase=args.getString("repeatPhase")
        assumeTrue(phase in setOf("capture","check","restore","diagnostic"))
        val token=requireNotNull(args.getString("repeatToken"));require(Regex("[a-f0-9]{8}").matches(token))
        val root="primary:Download/DataEater-repeat-sorter-test-$token" + if(args.getString("repeatSorted")=="true") "/Sorted" else ""
        val uri=android.provider.DocumentsContract.buildTreeDocumentUri("com.android.externalstorage.documents",root)
        val stateFile=File(context.cacheDir,"repeat-sorter-owner-state-$token.json")
        val prefs=context.getSharedPreferences("sorter-folders",android.content.Context.MODE_PRIVATE)
        val key="dataeater.download-folder-sorter";val customKey="$key.file-sorter";val sessions=SessionStore(context);val id="repeat-sorter-test-$token"
        when(phase) {
            "capture" -> {
                require(!stateFile.exists() && sessions.find(id)==null)
                val model="Qwen2.5-1.5B-Instruct_multi-prefill-seq_q8_ekv4096"
                require(File(com.dataeater.app.ai.ModelFiles.dataEaterDirectory(),"$model.litertlm").isFile)
                val modules=ModuleStore(File(context.filesDir,"modules"))
                val module=modules.all().firstOrNull{it.id==key} ?: context.assets.open("packs/downld_sorter.dataeater").use(modules::install)
                val state=JSONObject().put("folder",prefs.getString(key,null) ?: JSONObject.NULL)
                    .put("customFolder",prefs.getString(customKey,null) ?: JSONObject.NULL)
                    .put("choice",DatabaseChoice.stored(context) ?: JSONObject.NULL)
                    .put("beforeIds",JSONArray(sessions.all().map{it.id}))
                    .put("grants",JSONArray(context.contentResolver.persistedUriPermissions.map{it.uri.toString()}))
                require(prefs.getString(key,null)!=uri.toString())
                stateFile.writeText(state.toString())
                require(sessions.save(Session(id,"Repeat sorter test",modelName=model,useDatabase=false,moduleFingerprint=module.fingerprint,updatedAt=System.currentTimeMillis()+60_000)))
            }
            "check" -> {
                require(stateFile.isFile)
                assertEquals(uri,SorterFolderStore(context,key).restore())
                assertTrue(context.contentResolver.persistedUriPermissions.any{it.uri==uri && it.isReadPermission && it.isWritePermission})
                assertNotNull(sessions.find(id))
            }
            "diagnostic" -> {
                require(stateFile.isFile)
                val backend=ScopedSortBackend(context,uri)
                val oldId="$root/new-doc-01.pdf"
                val destination="$root/Sorted/Documents"
                assertNull(backend.child(root,oldId))
                assertNotNull(backend.child(destination,"$destination/new-doc-01.pdf"))
                try {
                    val path=android.provider.DocumentsContract.findDocumentPath(context.contentResolver,
                        android.provider.DocumentsContract.buildDocumentUriUsingTree(uri,oldId))
                    println("Old moved-document path lookup: returned=${path!=null}")
                } catch (problem: Exception) {
                    println("Old moved-document path lookup: ${problem.javaClass.name}; cause=${problem.cause?.javaClass?.name}")
                }
            }
            "restore" -> {
                val state=JSONObject(stateFile.readText());val customOld=state.opt("customFolder") as? String
                val customCurrent=prefs.getString(customKey,null);require(customCurrent==uri.toString() || customCurrent==customOld || customCurrent==null)
                val customEdit=prefs.edit();if(customOld==null)customEdit.remove(customKey) else customEdit.putString(customKey,customOld);require(customEdit.commit())
                val old=state.opt("folder") as? String
                val current=prefs.getString(key,null);require(current==uri.toString() || current==old || current==null)
                val edit=prefs.edit();if(old==null)edit.remove(key) else edit.putString(key,old);require(edit.commit())
                if((0 until state.getJSONArray("grants").length()).none{state.getJSONArray("grants").getString(it)==uri.toString()} && context.contentResolver.persistedUriPermissions.any{it.uri==uri}) {
                    context.contentResolver.releasePersistableUriPermission(uri,android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                }
                require(sessions.delete(id))
                val choice=state.opt("choice") as? String
                if(choice==null)DatabaseChoice.forget(context) else DatabaseChoice.remember(context,choice)
                val remaining=sessions.all().map{it.id}.toSet()
                (0 until state.getJSONArray("beforeIds").length()).forEach { assertTrue(state.getJSONArray("beforeIds").getString(it) in remaining) }
                assertEquals(old,prefs.getString(key,null))
                val after=context.contentResolver.persistedUriPermissions.map{it.uri.toString()}.toSet()
                (0 until state.getJSONArray("grants").length()).forEach { assertTrue(state.getJSONArray("grants").getString(it) in after) }
                require(stateFile.delete())
            }
        }
    }
}
