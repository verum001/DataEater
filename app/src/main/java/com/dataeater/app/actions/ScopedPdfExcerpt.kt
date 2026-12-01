package com.dataeater.app.actions

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Process
import android.provider.DocumentsContract
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.dataeater.app.ocr.OcrLanguage
import com.dataeater.app.ocr.OcrPolicy
import com.dataeater.app.ocr.OfflineOcr
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.Writer
import kotlin.coroutines.coroutineContext

/** App-controlled, consent-gated read adapter. No model-supplied URIs and no file writes outside private cache. */
object ScopedPdfExcerpt {
    private class TextLimit : java.io.IOException()
    suspend fun read(context: Context, tree: Uri, snapshot: ScopedMetadata.Snapshot, entry: ActionPacks.Entry, consent: Boolean, ocrLanguage: OcrLanguage? = null, onOcrPage: (Int) -> Unit = {}): String {
        require(consent && PdfNames.isPdf(entry) && entry in snapshot.entries) { "PDF read permission is required." }
        ScopedMetadata.checkTree(tree)
        require(context.checkUriPermission(tree, Process.myPid(), Process.myUid(), Intent.FLAG_GRANT_READ_URI_PERMISSION) == PackageManager.PERMISSION_GRANTED)
        // Re-query the selected scope. Broad model-storage permission is never used as authority.
        val current = ScopedMetadata.scan(context, tree)
        require(current.entries == snapshot.entries && current.documentUris == snapshot.documentUris) { "The selected folder changed. Scan again." }
        val uri = current.documentUris.getValue(entry.handle)
        val root = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        if (android.os.Build.VERSION.SDK_INT >= 29) require(DocumentsContract.isChildDocument(context.contentResolver, root, uri))
        else error("Safe PDF scope checks require Android 10 or newer.")
        return readBounded(context, entry.size, ocrLanguage, onOcrPage) { context.contentResolver.openInputStream(uri) }
    }

    internal suspend fun coverImages(context:Context,io:LocalSortBackend,node:SortedExecution.Node,expectedHash:String):List<String> {
        require(node.size in 1..PdfNames.MAX_FILE_BYTES && expectedHash.matches(Regex("[a-f0-9]{64}")))
        val temporary=File(context.cacheDir,"pdf-cover-${java.util.UUID.randomUUID()}");require(temporary.mkdir())
        try {
            val file=File(temporary,"input.pdf");val hash=java.security.MessageDigest.getInstance("SHA-256")
            io.openPdf(node).use{input->file.outputStream().use{output->val buffer=ByteArray(65536);var total=0L
                while(true){coroutineContext.ensureActive();val n=input.read(buffer);if(n<0)break;total+=n;require(total<=node.size);hash.update(buffer,0,n);output.write(buffer,0,n)}
                require(total==node.size)
            }}
            require(hash.digest().joinToString(""){"%02x".format(it)}==expectedHash && io.current(node)==node)
            return ParcelFileDescriptor.open(file,ParcelFileDescriptor.MODE_READ_ONLY).use{fd->PdfRenderer(fd).use{renderer->
                (0 until minOf(PdfNames.MAX_PAGES,renderer.pageCount)).map{index->
                    coroutineContext.ensureActive()
                    renderer.openPage(index).use{page->
                        val scale=minOf(1024.0/page.width,1448.0/page.height)
                        val bitmap=Bitmap.createBitmap((page.width*scale).toInt().coerceAtLeast(1),(page.height*scale).toInt().coerceAtLeast(1),Bitmap.Config.ARGB_8888)
                        try {bitmap.eraseColor(Color.WHITE);page.render(bitmap,null,null,PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            val bytes=java.io.ByteArrayOutputStream().use{out->require(bitmap.compress(Bitmap.CompressFormat.JPEG,75,out));out.toByteArray()}
                            require(bytes.size<=900_000)
                            "data:image/jpeg;base64,"+android.util.Base64.encodeToString(bytes,android.util.Base64.NO_WRAP)
                        }finally{bitmap.recycle()}
                    }
                }
            }}
        } finally {temporary.deleteRecursively()}
    }

    /** Bounded parser shared with synthetic device tests; callers must establish read authority. */
    internal suspend fun readBounded(context: Context, expectedSize: Long, ocrLanguage: OcrLanguage? = null, onOcrPage: (Int) -> Unit = {}, open: () -> java.io.InputStream?): String {
        require(expectedSize in 1..PdfNames.MAX_FILE_BYTES) { "PDF size is unknown or exceeds 64 MB." }
        val temporary = File(context.cacheDir, "pdf-name-${java.util.UUID.randomUUID()}")
        require(temporary.mkdir())
        try {
            val source = File(temporary, "input.pdf")
            open()?.use { input -> source.outputStream().use { output ->
                val buffer = ByteArray(65536); var total = 0L
                while (true) {
                    coroutineContext.ensureActive()
                    val n = input.read(buffer); if (n < 0) break
                    total += n; require(total <= PdfNames.MAX_FILE_BYTES && total <= expectedSize) { "PDF size changed or exceeds the limit." }
                    output.write(buffer, 0, n)
                }
                require(total == expectedSize) { "PDF changed while reading." }
            } } ?: error("Could not read the selected PDF.")
            coroutineContext.ensureActive()
            PDFBoxResourceLoader.init(context.applicationContext)
            return PDDocument.load(source, MemoryUsageSetting.setupMixed(8L * 1024 * 1024).setTempDir(temporary)).use { document ->
                require(document.currentAccessPermission.canExtractContent() && document.numberOfPages in 1..10000)
                val text = StringBuilder()
                val headings=mutableListOf<PdfHeadingLayout.Line>()
                val jobContext = coroutineContext
                var ocr: OfflineOcr? = null
                var renderer: PdfRenderer? = null
                var descriptor: ParcelFileDescriptor? = null
                try {
                    for (page in 1..minOf(PdfNames.MAX_PAGES, document.numberOfPages)) {
                        jobContext.ensureActive()
                        if (text.length >= PdfNames.MAX_TEXT) break
                        val pageText = StringBuilder()
                        val writer = object : Writer() {
                            override fun write(chars: CharArray, offset: Int, length: Int) {
                                jobContext.ensureActive()
                                val available = PdfNames.MAX_TEXT - pageText.length
                                pageText.append(chars, offset, minOf(length, available))
                                if (length > available) throw TextLimit()
                            }
                            override fun flush() {}
                            override fun close() {}
                        }
                        try {
                            object:PDFTextStripper() {
                                override fun writeString(value:String,positions:MutableList<com.tom_roush.pdfbox.text.TextPosition>) {
                                    if(headings.size<600 && positions.isNotEmpty()) {
                                        val first=positions.first();val last=positions.last();val fonts=positions.map{it.font.name.lowercase(java.util.Locale.ROOT)}
                                        val box=document.getPage(page-1).cropBox
                                        headings+=PdfHeadingLayout.Line(value.take(220),page,positions.map{it.fontSizeInPt}.average().toFloat(),fonts.any{"bold" in it || "black" in it || "heavy" in it},first.xDirAdj,first.yDirAdj,(last.xDirAdj+last.widthDirAdj-first.xDirAdj).coerceAtLeast(0f),box.width,box.height)
                                    }
                                    super.writeString(value,positions)
                                }
                            }.apply { startPage=page;endPage=page;sortByPosition=true }.writeText(document,writer)
                        } catch (_: TextLimit) { /* The excerpt has a fixed character budget. */ }
                        var selected=pageText.toString().filter { it=='\n' || it=='\t' || !it.isISOControl() }.trim()
                        if (ocrLanguage != null && OcrPolicy.needsOcr(selected)) {
                            if(renderer==null) {
                                descriptor=ParcelFileDescriptor.open(source,ParcelFileDescriptor.MODE_READ_ONLY)
                                renderer=PdfRenderer(descriptor!!)
                            }
                            if(ocr==null) ocr=OfflineOcr.open(context,ocrLanguage)
                            val recognised=renderer!!.openPage(page-1).use { rendered ->
                                val size=OcrPolicy.renderSize(rendered.width.toDouble(),rendered.height.toDouble())
                                val bitmap=Bitmap.createBitmap(size.width,size.height,Bitmap.Config.ARGB_8888)
                                try {
                                    bitmap.eraseColor(Color.WHITE)
                                    rendered.render(bitmap,null,null,PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                    jobContext.ensureActive()
                                    ocr!!.recognisePage(bitmap,true).let{result->
                                        result.lines.forEach{line->headings+=PdfHeadingLayout.Line(line.text,page,line.height.toFloat(),false,line.x.toFloat(),line.y.toFloat(),line.width.toFloat(),bitmap.width.toFloat(),bitmap.height.toFloat())}
                                        OcrPolicy.usableText(result.text,result.confidence)
                                    }
                                } finally { bitmap.recycle() }
                            }
                            jobContext.ensureActive()
                            onOcrPage(page)
                            if(recognised.count(Char::isLetterOrDigit)>selected.count(Char::isLetterOrDigit)) selected=recognised
                        }
                        if(text.isNotEmpty() && selected.isNotEmpty()) text.append("\n\n")
                        text.append(selected.take(maxOf(0,PdfNames.MAX_TEXT-text.length)))
                    }
                    PdfHeadingLayout.excerpt(text.toString().trim(),headings)
                } finally { ocr?.close();renderer?.close();descriptor?.close() }

            }
        } finally { temporary.deleteRecursively() }
    }
}
