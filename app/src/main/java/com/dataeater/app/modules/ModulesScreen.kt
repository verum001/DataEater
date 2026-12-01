package com.dataeater.app.modules

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.dataeater.app.data.DatabaseFiles
import com.dataeater.app.ui.theme.DataEaterButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModulesScreen(databases: List<DatabaseFiles.DatabaseFile>, refreshKey: Int = 0, onLoad: (Modules.Definition) -> Unit,
    onDownload: () -> Unit, onBack: () -> Unit, onCreate:()->Unit={}, onRefresh:()->Unit={},
    onDeleteDatabase:(DatabaseFiles.DatabaseFile)->Unit={}, onSearchSeveral:()->Unit={},hasStorageAccess:Boolean=true,onGrantStorage:()->Unit={}) {
    val context=LocalContext.current
    val store=remember{ModuleStore(java.io.File(context.filesDir,"modules"))}
    val availability=remember{PackAvailability(context)}
    var installed by remember{mutableStateOf<List<Modules.Definition>>(emptyList())}
    var external by remember{mutableStateOf<List<Modules.Definition>>(emptyList())}
    var enabledRevision by remember{mutableStateOf(0)}
    var status by remember{mutableStateOf("")};var busy by remember{mutableStateOf(false)}
    var catalogue by remember{mutableStateOf(false)};var removing by remember{mutableStateOf<Modules.Definition?>(null)}
    val scope=rememberCoroutineScope()
    LaunchedEffect(refreshKey,databases) {
        installed=withContext(Dispatchers.IO){store.all()}
        external=withContext(Dispatchers.IO){if(hasStorageAccess)DatabaseFiles.findActionPacks() else emptyList()}
    }
    fun install(name:String,open:()->java.io.InputStream) {
        if(busy)return;busy=true
        scope.launch {
            try {
                val added=withContext(Dispatchers.IO){open().use{PackImport.install(it,name,DatabaseFiles.folder(),store)}}
                installed=withContext(Dispatchers.IO){store.all()};onRefresh()
                status="${added.displayName} installed."
            }catch(cancelled:kotlinx.coroutines.CancellationException){throw cancelled}
            catch(problem:Exception){status=problem.message?.take(180) ?: "Could not import this pack."}
            finally{busy=false}
        }
    }
    val picker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->
        if(uri!=null){
            val name=runCatching{context.contentResolver.query(uri,arrayOf(android.provider.OpenableColumns.DISPLAY_NAME),null,null,null)?.use{if(it.moveToFirst())it.getString(0) else null}}.getOrNull() ?: "imported.dataeater"
            install(name){context.contentResolver.openInputStream(uri) ?: error("Could not read pack.")}
        }
    }
    BackHandler(enabled=!busy){onBack()}
    if(catalogue)AlertDialog(onDismissRequest={catalogue=false},title={Text("Download pack")},text={
        Column(verticalArrangement=Arrangement.spacedBy(12.dp)) {
            // The catalogue is data, not a compiled list of named packs.
            val bundled=remember{context.assets.list("packs").orEmpty().filter{it.endsWith(".dataeater")}.mapNotNull{file->runCatching{context.assets.open("packs/$file").use{storeInput->
                val temp=java.io.File.createTempFile("pack-catalogue-",".tmp",context.cacheDir)
                try{temp.outputStream().use{storeInput.copyTo(it)};file to PackContainers.read(temp)}finally{temp.delete()}
            }}.getOrNull()}}
            bundled.forEach{(file,definition)->DataEaterButton(onClick={catalogue=false;install(file){context.assets.open("packs/$file")}}){Text(definition.displayName)}}
            DataEaterButton(onClick={catalogue=false;onDownload()}){Text("Browse online catalogue")}
        }
    },confirmButton={DataEaterButton(onClick={catalogue=false}){Text("Close")}})
    removing?.let{definition->AlertDialog(onDismissRequest={removing=null},title={Text("Remove ${definition.displayName}?")},
        text={Text("Remove this installed pack. Chats, private keys and original import sources are kept.")},
        confirmButton={DataEaterButton(onClick={
            removing=null;busy=true;scope.launch{try{
                val database=databases.firstOrNull{definition.database==it.file.name && definition.isDocumentFile}
                if(database!=null)onDeleteDatabase(database) else withContext(Dispatchers.IO){
                    if(installed.any{it.fingerprint==definition.fingerprint})store.remove(definition.fingerprint)
                    else {val candidates=DatabaseFiles.findAllPacks().filter{runCatching{PackContainers.read(it.file).fingerprint==definition.fingerprint}.getOrDefault(false)};candidates.forEach{com.dataeater.app.data.DatabaseDeletion.delete(it.file,DatabaseFiles.folder())}}
                }
                installed=withContext(Dispatchers.IO){store.all()};external=withContext(Dispatchers.IO){DatabaseFiles.findActionPacks()};onRefresh();status="Pack removed."
            }catch(_:Exception){status="Could not remove pack."}finally{busy=false}}
        }){Text("Remove")}},dismissButton={DataEaterButton(onClick={removing=null}){Text("Cancel")}})}
    Scaffold(topBar={TopAppBar(title={Text("Pack settings")},navigationIcon={DataEaterButton(onClick=onBack,enabled=!busy){Text("Back")}})}){padding->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
            if(!hasStorageAccess)DataEaterButton(onClick=onGrantStorage){Text("Allow storage access")}
            Text("Tap a pack to open it in chat. Checkboxes show or hide packs in the selector; files and saved chats are kept.")
            val definitions=(installed+external+databases.map{Modules.knowledge(it.file.name)}).distinctBy{it.fingerprint}
            Text("Available packs (${definitions.size})",style=MaterialTheme.typography.titleMedium)
            OutlinedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(8.dp)) {
                    definitions.forEach{pack->
                        val available=pack.database==null || databases.any{it.file.name==pack.database}
                        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                            Column(Modifier.weight(1f).clickable(enabled=available && !busy){onLoad(pack)}.padding(8.dp)){
                                Text(pack.displayName,style=MaterialTheme.typography.titleMedium)
                                var expanded by remember(pack.fingerprint){mutableStateOf(false)}
                                TextButton(onClick={expanded=!expanded}){Text(if(expanded)"Hide description" else "Show description")}
                                if(expanded)Text(pack.description,style=MaterialTheme.typography.bodySmall)
                                if(!available)Text("Referenced document pack is missing.")
                            }
                            key(enabledRevision){Checkbox(checked=availability.enabled(pack.fingerprint),onCheckedChange={enabled->
                                runCatching{availability.set(pack.fingerprint,enabled);enabledRevision++}.onFailure{status="Could not save pack availability."}
                            },enabled=!busy,modifier=Modifier.semantics{contentDescription="Show ${pack.displayName} in selector"})}
                            IconButton(onClick={removing=pack},enabled=!busy){Icon(Icons.Default.Delete,contentDescription="Remove ${pack.displayName}",tint=MaterialTheme.colorScheme.error)}
                        }
                        HorizontalDivider()
                    }
                    if(definitions.isEmpty())Text("No packs installed.")
                }
            }
            DataEaterButton(onClick={catalogue=true},enabled=!busy,modifier=Modifier.fillMaxWidth()){Text("Download pack")}
            DataEaterButton(onClick={picker.launch(arrayOf("*/*"))},enabled=!busy && hasStorageAccess,modifier=Modifier.fillMaxWidth()){Text("Import pack")}
            if(databases.isNotEmpty())DataEaterButton(onClick=onSearchSeveral,enabled=!busy,modifier=Modifier.fillMaxWidth()){Text("Search in several packs")}
            DataEaterButton(onClick=onCreate,enabled=!busy,modifier=Modifier.fillMaxWidth()){Text("Create pack")}
            DataEaterButton(onClick=onRefresh,enabled=!busy){Text("Refresh")}
            if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
            if(status.isNotBlank())Text(status)
        }
    }
}
