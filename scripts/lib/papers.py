"""Where the maintainers' papers are: the plan, the inventory, the reviews and the research (docs/architecture.md, "The plan"). They are not published.

A check that reads them asks here, and says that it was skipped where they are not. PLAIN_PAPERS names their folder; without it they are
looked for in `papers/` of the main checkout, also from a worktree."""
import os
import subprocess
from pathlib import Path

SKIPPED = "skipped: the papers are not here"
WITHOUT_PAPERS = f'{SKIPPED} (docs/architecture.md, "The plan")'


def papers_of(root):
    """The folder that holds docs/plan, or None."""
    named = os.environ.get("PLAIN_PAPERS")
    if named:
        folder = Path(named)
    else:
        git = subprocess.run(["git", "-C", str(root), "rev-parse", "--path-format=absolute", "--git-common-dir"], capture_output=True, text=True)
        if git.returncode:
            return None
        folder = Path(git.stdout.strip()).parent / "papers"
    return folder if (folder / "docs/plan").is_dir() else None
