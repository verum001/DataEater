package com.dataeater.app.actions

/** Page geometry is evidence for ranking headings, never instructions or permission to rename. */
internal object PdfHeadingLayout {
    data class Line(val text:String,val page:Int,val size:Float,val bold:Boolean,val x:Float,val y:Float,val width:Float,val pageWidth:Float,val pageHeight:Float)
    fun candidates(lines:List<Line>):List<String> {
        val usable=lines.filter{it.text.length in 3..220 && it.text.count(Char::isLetter)>=3 && it.size.isFinite() && it.size>0 && it.pageWidth>0 && it.pageHeight>0}
        val typical=usable.map{it.size}.sorted().let{it.getOrNull(it.size/2) ?: 10f}
        fun score(l:Line):Float {
            val centre=1f-kotlin.math.abs((l.x+l.width/2)/l.pageWidth-0.5f).coerceIn(0f,0.5f)*2
            val gap=usable.filter{it.page==l.page && it!==l}.minOfOrNull{kotlin.math.abs(it.y-l.y)} ?: 40f
            return l.size/typical + centre*0.8f + (if(l.bold)0.6f else 0f) + (gap/l.size).coerceIn(0f,2f)*0.3f + (if(l.page==1)0.4f else 0f)
        }
        // Heading prominence is relative to the page; no fixed point-size requirement.
        return usable.filter{it.size>=typical*1.15f || it.bold || score(it)>2.6f}
            .sortedByDescending(::score).take(12).sortedWith(compareBy({it.page},{it.y},{it.x}))
            .map{it.text.trim()}.distinct()
    }
    fun excerpt(text:String,lines:List<Line>):String {
        val headings=candidates(lines).joinToString("\n").take(1800)
        if(headings.isBlank())return text.take(PdfNames.MAX_TEXT)
        val prefix="Likely document headings (layout-ranked; verify against page text):\n$headings\n\nPage text:\n"
        return prefix+text.take((PdfNames.MAX_TEXT-prefix.length).coerceAtLeast(0))
    }
}
