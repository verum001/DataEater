package com.dataeater.app.actions

import org.junit.Assert.*
import org.junit.Test

class PdfHeadingLayoutTest {
    @Test fun titleSizeCentreWhitespaceAndBoldOutrankSmallBodyText() {
        val body=(1..20).map{PdfHeadingLayout.Line("Copyright address paragraph $it",1,10f,false,40f,400f+it*12,500f,600f,800f)}
        val title=PdfHeadingLayout.Line("ISUZU TROOPER 1994",1,30f,true,130f,160f,340f,600f,800f)
        val kind=title.copy(text="SERVICE MANUAL",y=220f,size=26f)
        val headings=PdfHeadingLayout.candidates(body+title+kind)
        assertEquals(listOf("ISUZU TROOPER 1994","SERVICE MANUAL"),headings)
        val excerpt=PdfHeadingLayout.excerpt("body ".repeat(2000),body+title+kind)
        assertTrue(excerpt.indexOf("ISUZU")<excerpt.indexOf("body"));assertTrue(excerpt.length<=PdfNames.MAX_TEXT)
    }
    @Test fun meaningfulModelNumbersStayReadableWhileRandomCodesAreCandidates() {
        assertFalse(PdfNames.unclear("EX135W service manual.pdf"));assertFalse(PdfNames.unclear("ISUZU Trooper 1994.pdf"))
        assertTrue(PdfNames.unclear("A9fqX7szP2weR8.pdf"));assertTrue(PdfNames.unclear("34545we3.pdf"))
    }
    @Test fun onlineRequestContainsOnlyExplicitBoundedPageDataAndNoTools() {
        val body=OnlinePdfNaming.request("google/gemini-2.5-flash","Synthetic title",listOf("data:image/jpeg;base64,AAAA"))
        val json=org.json.JSONObject(body);assertFalse(json.has("tools"));assertFalse(body.contains("file://"));assertFalse(body.contains("history"))
        assertEquals("deny",json.getJSONObject("provider").getString("data_collection"))
        try{OnlinePdfNaming.request("bad model","x",listOf("data:image/jpeg;base64,AAAA"));fail("Invalid model accepted")}catch(_:IllegalArgumentException){}
        try{OnlinePdfNaming.request("model","x",listOf("file:///private"));fail("Local path accepted")}catch(_:IllegalArgumentException){}
    }
}
