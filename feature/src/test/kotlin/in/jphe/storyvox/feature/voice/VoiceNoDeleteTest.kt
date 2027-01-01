package `in`.jphe.storyvox.feature.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * #1909 (CLAUDE.md: anything that sends, buys or deletes stays out of voice without the owner's own word): no voice source calls a
 * delete. The names are read from the data layer itself (every core-data main source: each function whose @Query is a DELETE or that is
 * annotated @Delete, every function named remove* / delete* / clear* / purge* / drop* / wipe* / erase*, and ShelfRepository.toggle,
 * which removes a showing row), so a new delete in the data layer is covered without editing this test.
 */
class VoiceNoDeleteTest {

    private val root: File = generateSequence(File("").absoluteFile) { it.parentFile }
        .first { File(it, "settings.gradle.kts").isFile || File(it, "settings.gradle").isFile }

    private fun kotlinFiles(dir: String): List<File> =
        File(root, dir).walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()

    /** Kotlin source without comments, so a delete named in a comment is not a call. */
    private fun code(text: String): String =
        text.replace(Regex("/\\*[\\s\\S]*?\\*/"), " ").replace(Regex("//[^\\n]*"), "")

    private fun deleteNames(): Set<String> {
        val names = mutableSetOf("toggle")
        val data = kotlinFiles("core-data/src/main/kotlin")   // r3: all of core-data (WalletStore.clearMaterialized, SessionHydrator.clear)
        for (f in data) {
            val s = code(f.readText())
            Regex("@(?:Delete\\b|Query\\(\\s*(?:\"\"\")?\"?\\s*DELETE\\b)[\\s\\S]*?\\bfun\\s+(\\w+)").findAll(s).forEach { names += it.groupValues[1] }
            Regex("\\bfun\\s+((?:remove|delete|clear|purge|drop|wipe|erase)\\w*)\\s*\\(").findAll(s).forEach { names += it.groupValues[1] }
        }
        return names
    }

    private fun calls(text: String, names: Set<String>): List<String> =
        code(text).lines().flatMapIndexed { i, line ->
            names.filter { n -> Regex("(?:\\.|::)\\s*${Regex.escape(n)}\\b\\s*(?:\\(|\\{|$|[,)])").containsMatchIn(line) }
                .map { n -> "line ${i + 1}: $n in `${line.trim()}`" }
        }

    @Test fun `the delete names are read from the data layer`() {
        val names = deleteNames()
        for (n in listOf("remove", "clearForFiction", "removeFromLibrary", "toggle")) assertTrue("missing $n in $names", n in names)
        // r3: every core-data source, not only the DAOs and repositories (WalletStore, SessionHydrator)
        for (n in listOf("clearMaterialized", "clear")) assertTrue("missing $n in $names", n in names)
    }

    @Test fun `the scan sees a delete call and passes the open-the-shelf answer`() {
        val names = deleteNames()
        assertEquals(1, calls("{ id, s -> shelfRepo.remove(id, s) }", names).size)
        assertEquals(1, calls("val f = shelfRepo::remove", names).size)
        assertEquals(0, calls("hands.openShelf(offShelf.shelf)\n// shelfRepo.remove(id, s) in a comment", names).size)
        assertEquals(0, calls("is VoiceCommand.RemoveThisFromShelf -> ok = false", names).size)
    }

    @Test fun `no voice source calls a delete`() {
        val names = deleteNames()
        val voice = kotlinFiles("feature/src/main/kotlin/in/jphe/storyvox/feature/voice")
        assertTrue("no voice sources found under ${root.path}", voice.size >= 5)
        val hits = voice.flatMap { f -> calls(f.readText(), names).map { "${f.name} $it" } }
        assertEquals("voice must never delete (it opens the screen instead); found:\n" + hits.joinToString("\n"), emptyList<String>(), hits)
    }
}
