import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class PapersTest {
    @field:TempDir lateinit var folder: File
    private val main get() = folder.canonicalFile.resolve("main")

    @Test fun aWorktreeFindsThoseOfTheMainCheckout() {
        val papers = main.resolve("papers").also { it.resolve("docs/plan").mkdirs() }
        main.resolve(".git/worktrees/tree").mkdirs()
        main.resolve(".git/worktrees/tree/commondir").writeText("../..\n")
        val tree = main.resolve(".claude/worktrees/tree").also { it.mkdirs() }
        tree.resolve(".git").writeText("gitdir: ${main.resolve(".git/worktrees/tree")}\n")
        assertEquals(papers, papersOf(main, null))
        assertEquals(papers, papersOf(tree, null))
    }

    @Test fun thereMayBeNone() {
        main.resolve(".git").mkdirs()
        assertNull(papersOf(main, null))
        assertNull(papersOf(folder, null))
    }

    @Test fun theFolderCanBeNamed() {
        assertNull(papersOf(main, folder.path))
        folder.resolve("docs/plan").mkdirs()
        assertEquals(folder, papersOf(main, folder.path))
    }
}
