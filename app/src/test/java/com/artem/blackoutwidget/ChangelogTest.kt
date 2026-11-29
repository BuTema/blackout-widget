package com.artem.blackoutwidget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ChangelogTest {
    private fun file(language: String) = File("src/main/assets/changelog/$language.md").readText()

    @Test
    fun parsesVersionsAndTheRunningBuild() {
        val entries = Changelog.parse("## next\n- a\n- b\n## 1.0.42\n- c\n", nextVersion = 50)
        assertEquals(listOf(50, 42), entries.map { it.version })
        assertEquals(listOf("a", "b"), entries[0].items)
    }

    @Test
    fun onlyNewerVersionsAreListed() {
        val text = "## 1.0.44\n- new\n## 1.0.43\n- middle\n## 1.0.42\n- old\n"
        assertEquals("• new\n• middle", Changelog.newerThan(text, 42))
        assertEquals("", Changelog.newerThan(text, 44))
    }

    @Test
    fun everyLanguageListsTheSameVersions() {
        val versions = listOf("uk", "ru", "en").map { l -> Changelog.parse(file(l), 9999).map { it.version } }
        assertTrue(versions[0].isNotEmpty())
        assertEquals(versions[0], versions[1])
        assertEquals(versions[0], versions[2])
    }
}
