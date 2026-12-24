// FB2 books made or edited by hand: elements left open, the <style>
// element, pictures whose ids a file name can't hold. Each was wrong before
// its fix.
package com.aydinnasibli.phylla.core.engine

import kotlin.test.Test
import kotlin.test.assertEquals

private fun fb2(body: String, more: String = "") =
    "<?xml version=\"1.0\" encoding=\"utf-8\"?><FictionBook xmlns:l=\"http://www.w3.org/1999/xlink\"><description><title-info><book-title>T</book-title><lang>tr</lang></title-info></description>" +
        "<body>$body</body>$more</FictionBook>"

private const val NOTES = "<body name=\"notes\"><section id=\"n1\"><p>Not.</p></section></body>"

class Fb2ElementsLeftOpenTest {
    @Test
    fun `an emphasis or a note’s a left open in a paragraph ends with it, not at the end of the book`() {
        val blocks = ingestBytes(enc(fb2("<section><p>Bir <emphasis>iki</p><p>üç dört</p><p>beş <a l:href=\"#n1\" type=\"note\">[1]</p><p>altı yedi</p></section>", NOTES)), "x.fb2").blocks
        assertEquals(
            listOf(
                listOf(Run("Bir "), Run("iki", ITALIC)),
                listOf(Run("üç dört")),
                listOf(Run("beş "), Run("[1]", SUP or LINK, "#n1")),
                listOf(Run("altı yedi")),
                listOf(Run("Not.")),
            ),
            blocks.map { it.r },
        )
    }

    @Test
    fun `an epigraph or a title left open ends with its section`() {
        val r = ingestBytes(
            enc(fb2("<section><epigraph><p>Söz.</p></section><section><title><p>İkinci Bölüm</section><section><p>Metin.</p></section>")),
            "x.fb2",
        )
        assertEquals(listOf("q:Söz.", "h:İkinci Bölüm", "p:Metin."), r.blocks.map { "${it.k.code}:${blockText(it)}" })
        assertEquals(listOf("İkinci Bölüm"), r.manifest.toc.map { it.t })
    }
}

class Fb2StyleElementTest {
    @Test
    fun `keeps its text - in FB2 it marks text in a style of the book’s own, it holds no style sheet`() {
        val blocks = ingestBytes(enc(fb2("<section><p>Bir <style name=\"foreign lang\">çok <emphasis>önemli</emphasis></style> metin.</p></section>")), "x.fb2").blocks
        assertEquals(listOf(Run("Bir çok "), Run("önemli ", ITALIC), Run("metin.")), blocks[0].r)
    }
}

class Fb2PicturesTest {
    @Test
    fun `two ids that make the same file name (letters a file name can’t hold) get files of their own`() {
        val xml = fb2(
            "<section><image l:href=\"#обложка.jpg\"/><image l:href=\"#рисунок.jpg\"/><image l:href=\"#pic\"/></section>",
            "<binary id=\"обложка.jpg\" content-type=\"image/jpeg\">AAAA</binary><binary id=\"рисунок.jpg\" content-type=\"image/jpeg\">BBBB</binary><binary id=\"pic\" content-type=\"image/png\">CCCC</binary>",
        )
        val r = ingestBytes(enc(xml), "x.fb2")
        fun fileOf(id: String) = (r.manifest.images[id] as ImageRef.File).file
        assertEquals(3, listOf("обложка.jpg", "рисунок.jpg", "pic").map(::fileOf).toSet().size)
        assertEquals("AAAA", r.sink.images[fileOf("обложка.jpg")])
        assertEquals("BBBB", r.sink.images[fileOf("рисунок.jpg")])
        // A name that needn't change stays as it was.
        assertEquals("b_pic.png", fileOf("pic"))
    }
}
