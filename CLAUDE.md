@AGENTS.md

## Claude Code

- Before you call a UI change done, view the device or emulator screenshots with the Read tool.
- Build features with the subagent loop in `docs/workflow.md`: implement, verify, run code/perf and design reviews, then iterate. Reviews run on Codex (`codex exec -m gpt-6.3-astra`) and, for risky changes, also on agy (`gemini-4-neon-high`, plan mode), never on Claude subagents.
- Give subagents the rules in AGENTS.md. Have them work in their own worktree (`wt`, under `.claude/worktrees/`), and merge their work into `dev` only after review.
- The iPhone repo is read-only from here. Changes it needs (server, protocol, shared vectors) go through its own lead and its own branches.
- Subagents never push. What is pushed is public: read `docs/workflow.md`, "Before a push".
- Clean up after yourself and after every subagent you start. Before you finish, check that no emulators, build or test files, worktrees or branches you or they created are left behind.
