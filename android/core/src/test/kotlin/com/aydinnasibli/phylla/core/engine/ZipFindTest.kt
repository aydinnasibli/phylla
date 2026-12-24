// EPUBs often link files with the wrong case ("Images/Cover.JPG" for
// "images/cover.jpg"): entries are found anyway, the same one every time.
package com.aydinnasibli.phylla.core.engine

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ZipFindTest {
    @Test
    fun `finds entries by exact path first, then ignoring case`() {
        val zip = ZipArchive.open(
            BytesSource(zipOf(linkedMapOf("OEBPS/images/cover.jpg" to enc("a"), "OEBPS/Text/ch1.xhtml" to enc("b"), "OEBPS/text/CH1.xhtml" to enc("c")))),
        )
        assertEquals("OEBPS/images/cover.jpg", zip.find("OEBPS/images/cover.jpg")?.name)
        assertEquals("OEBPS/images/cover.jpg", zip.find("oebps/Images/Cover.JPG")?.name)
        // Exact matches win; among case-only twins, the first in the archive.
        assertEquals("OEBPS/text/CH1.xhtml", zip.find("OEBPS/text/CH1.xhtml")?.name)
        assertEquals("OEBPS/Text/ch1.xhtml", zip.find("oebps/text/ch1.xhtml")?.name)
        assertNull(zip.find("OEBPS/missing.png"))
    }
}
