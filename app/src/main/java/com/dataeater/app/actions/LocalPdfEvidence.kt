package com.dataeater.app.actions

import android.content.Context
import com.dataeater.app.ocr.OcrLanguage
import java.security.DigestInputStream
import java.security.MessageDigest

internal object LocalPdfEvidence {
    data class Excerpt(val text: String,val sha256: String)
    suspend fun read(context:Context,io:LocalSortBackend,source:SortedExecution.Node,consent:Boolean,ocr:OcrLanguage?,onOcrPage:(Int)->Unit={}):Excerpt {
        require(consent)
        val digest=MessageDigest.getInstance("SHA-256")
        val text=ScopedPdfExcerpt.readBounded(context,source.size,ocr,onOcrPage) { DigestInputStream(io.openPdf(source),digest) }
        require(io.current(source)==source) { "PDF changed while reading." }
        return Excerpt(text,digest.digest().joinToString(""){"%02x".format(it)})
    }
}
