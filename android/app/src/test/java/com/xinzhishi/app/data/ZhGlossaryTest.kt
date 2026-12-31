package com.xinzhishi.app.data

import java.io.File
import org.junit.Assert.*
import org.junit.Test

class ZhGlossaryTest {
    @Test fun domainCoverageAndReverseLookup() {
        val fixture = File(
            checkNotNull(javaClass.classLoader?.getResource("fixtures/v31/domain_titles_50.json")) {
                "Missing test fixture: domain_titles_50.json"
            }.toURI(),
        )
        val titles = (FeedParser.parseJson(fixture.readBytes()) as List<*>).filterIsInstance<String>()
        val hits = titles.count { ZhGlossary.match(it).isNotEmpty() }
        println("Glossary entries=" + ZhGlossary.entries.size + ", domain hits=$hits/" + titles.size)
        assertEquals(50, titles.size)
        assertTrue(hits >= 43)
        assertTrue(ZhGlossary.entries.map { it.zh }.distinct().size >= 300)
        assertEquals("氧空位", ZhGlossary.lookup("oxygen vacancies")?.zh)
        assertEquals("oxygen vacancy", ZhGlossary.lookup("氧空位")?.english?.first())
        assertEquals("α-MnO₂", ZhGlossary.match("α-MnO₂").first().zh)
        assertTrue(ZhGlossary.match("An unrelated announcement about train schedules").isEmpty())
    }
}
