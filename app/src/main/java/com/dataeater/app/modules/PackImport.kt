package com.dataeater.app.modules

import com.dataeater.app.data.*
import java.io.File
import java.io.InputStream
import java.nio.file.Files

/** One import entry point; content readers retain their own integrity/crypto rules. */
internal object PackImport {
    fun install(input:InputStream,name:String,directory:File,store:ModuleStore):Modules.Definition {
        require(directory.isDirectory || directory.mkdirs())
        val temporary=File.createTempFile("pack-import-",".tmp",directory)
        try {
            val budget = minOf(IllustratedPacks.ARCHIVE_LIMIT, directory.usableSpace - 16L * 1024 * 1024)
            temporary.outputStream().use { out ->
                val buffer = ByteArray(65536)
                var total = 0L
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    total += n
                    require(n > 0 && total <= budget) { "Insufficient free space or invalid archive size." }
                    out.write(buffer, 0, n)
                }
            }
            // Legacy JSON and declarative ZIPs use the bounded immutable store.
            if(PackContainers.isAction(temporary) || temporary.inputStream().use{it.read()}!=0x50)return temporary.inputStream().use(store::install)
            Modules.databaseName(name)
            when(val status=DatabaseLock.inspect(temporary)) {
                is DatabaseLock.Status.Unreadable -> error(status.reason)
                is DatabaseLock.Status.Open -> DatabaseReader.openFile(temporary)
                is DatabaseLock.Status.Locked -> {
                    val payload=DatabaseReader.readBytesFromPackage({temporary.inputStream()},"payload.enc",DatabaseLimits.MAX_ENTRY_BYTES,DatabaseLimits.MAX_ENTRIES)
                    DatabaseIntegrity.verify(DatabaseReader.manifestTextOf(temporary),"payload.enc",payload)
                }
            }
            val target=File(directory,name);require(!target.exists()){ "A pack with this filename already exists. Nothing was replaced." }
            Files.move(temporary.toPath(),target.toPath())
            return Modules.knowledge(name)
        }finally{temporary.delete()}
    }
}
