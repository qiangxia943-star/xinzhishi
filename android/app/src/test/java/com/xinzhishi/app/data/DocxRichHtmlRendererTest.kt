package com.xinzhishi.app.data

import java.io.File
import org.junit.Assert.*
import org.junit.Test

class DocxRichHtmlRendererTest {
    private fun fixture(name: String): File {
        val url = checkNotNull(javaClass.classLoader?.getResource("fixtures/v31/$name")) { "Missing test fixture: $name" }
        return File(url.toURI())
    }

    @Test fun structuredDocument() {
        val file = fixture("structured_fixture.docx")
        val html = DocxRichHtmlRenderer.render(file, true)
        for (token in listOf("data-theme=\"dark\"", "<sub>2</sub>", "<sup>-9</sup>", "<b>", "<i>", "<u>",
            "text-align:center", "colspan=\"2\"", "rowspan=\"2\"", "data:image/png;base64,", "class=\"page-break\"",
            "1. ", "a) ", "• ", "https://example.org/research")) assertTrue(token, html.contains(token))
        assertFalse(html.contains("<script"))
        assertFalse(html.contains("prefers-color-scheme"))
        assertTrue(DocxRichHtmlRenderer.render(file, false).contains("data-theme=\"light\""))
    }

    @Test fun structuredDocumentKeepsTablesAndImages() {
        val html = DocxRichHtmlRenderer.render(fixture("structured_fixture.docx"), false)
        val images = Regex("data:image/").findAll(html).count()
        val tables = Regex("<table>").findAll(html).count()
        println("structured_fixture A1 images=$images tables=$tables")
        assertTrue(images > 0 && tables > 0)
    }
}
