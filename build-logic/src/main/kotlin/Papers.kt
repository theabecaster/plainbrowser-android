import java.io.File

/** What a check says where the papers are not. */
const val WITHOUT_PAPERS = "skipped: the papers are not here (docs/architecture.md, \"The plan\")"

/**
 * Where the maintainers' papers are, or null: the plan is not published, and a check that reads it is left out without it. The twin of scripts/lib/papers.py.
 * PLAIN_PAPERS names their folder. Without it they are looked for in `papers/` of the main checkout of [root], also from a worktree.
 */
fun papersOf(root: File, named: String? = System.getenv("PLAIN_PAPERS")): File? {
    val folder = if (!named.isNullOrEmpty()) File(named) else {
        val git = root.resolve(".git")
        // In a worktree `.git` is a file that names its folder, and that one names the folder of all of them.
        val own = if (git.isFile) root.resolve(git.readText().substringAfter("gitdir:").trim()) else git
        val shared = own.resolve("commondir").takeIf { it.isFile }?.let { own.resolve(it.readText().trim()) } ?: own
        shared.canonicalFile.parentFile.resolve("papers")
    }
    return folder.takeIf { it.resolve("docs/plan").isDirectory }
}
