package com.nova.ai.documents

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class DocumentClassifierTest {
    @Test fun hebrewInvoice() {
        val c = DocumentClassifier.classify("scan001.pdf", "חשבונית מס מספר 1234\nתאריך: 14/03/2026\nסכום לתשלום 500 ש\"ח כולל מע\"מ")
        assertEquals("חשבוניות", c.category)
        assertEquals(LocalDate.of(2026, 3, 14), c.date)
    }

    @Test fun categories() {
        assertEquals("ביטוחים", DocumentClassifier.classify("doc.pdf", "פוליסת ביטוח רכב — הפניקס. המבוטח: ישראל ישראלי").category)
        assertEquals("רפואי", DocumentClassifier.classify("x.pdf", "סיכום ביקור רופא, מכבי שירותי בריאות, מרשם").category)
        assertEquals("חוזים", DocumentClassifier.classify("x.docx", "הסכם שכירות בין הצדדים").category)
        assertEquals("עבודה", DocumentClassifier.classify("payslip_march.pdf", "Salary slip — employer: ACME").category)
        assertEquals("לימודים", DocumentClassifier.classify("x.pdf", "University course exam results").category)
        assertEquals(DocumentClassifier.UNCLASSIFIED, DocumentClassifier.classify("IMG_1.pdf", "lorem ipsum").category)
    }

    @Test fun respectsUserFolderSelection() {
        val c = DocumentClassifier.classify("x.pdf", "חשבונית מס", allowedCategories = listOf("חוזים"))
        assertEquals(DocumentClassifier.UNCLASSIFIED, c.category)
    }

    @Test fun filenameGeneration() {
        val c = Classification("חשבוניות", 0.8, LocalDate.of(2026, 3, 14), listOf("חשבונית מס"))
        assertEquals("חשבוניות_2026-03-14_חשבונית מס.pdf", FilenameGenerator.generate("scan001.PDF", c, LocalDate.of(2020, 1, 1)))
        assertEquals("חשבוניות_2026-03-14_חשבונית מס_2.pdf", FilenameGenerator.generate("scan001.pdf", c, LocalDate.now(), setOf("חשבוניות_2026-03-14_חשבונית מס.pdf")))
        assertFalse(FilenameGenerator.sanitize("a/b:c*d?\"e").contains(Regex("[/:*?\"]")))
    }

    @Test fun docxTextExtraction() {
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { z ->
            z.putNextEntry(ZipEntry("word/document.xml"))
            z.write("<w:document><w:body><w:p><w:r><w:t>הסכם שכירות</w:t></w:r></w:p><w:p><w:r><w:t>A &amp; B</w:t></w:r></w:p></w:body></w:document>".toByteArray())
            z.closeEntry()
        }
        val text = OfficeText.extract(ByteArrayInputStream(bos.toByteArray()), "contract.docx")
        assertTrue(text.contains("הסכם שכירות")); assertTrue(text.contains("A & B"))
        assertEquals("", OfficeText.extract(ByteArrayInputStream(ByteArray(0)), "a.pdf"))
    }
}
