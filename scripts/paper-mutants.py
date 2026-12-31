#!/usr/bin/env python3
"""Breaks the paper layer's numbers and its way from getting ready to its end one by one, in a copy, and checks that the tests of :ui:design-system notice
each. What it draws is not here: its tests need a phone.

scripts/paper-mutants.py [part of a name ...]

Runs in the job queue. Exit 1: a broken rule that no test noticed, or a rule whose line is gone. The names begin with fold, dive, mesh, turn or stage.
"""
import pathlib
import sys

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent / "lib"))
import mutants  # noqa: E402

LINE, TURN = "PaperTimeline.kt", "PaperTurn.kt"

# Name, file, the line as it is, the line broken.
BREAKS = [
    ("fold: another curve", LINE, "bezier(it, 0.33, 0.67) < x", "bezier(it, 0.3, 0.67) < x"),
    ("fold: a wider roll at its end", LINE, "5 + (0.05 - 5)", "5 + (0.5 - 5)"),
    ("fold: it tightens sooner", LINE, "(progress - 0.75) / 0.25", "(progress - 0.7) / 0.3"),
    ("fold: the shade lands with the end", LINE, "progress(it) < 0.99", "progress(it) < 0.999"),
    ("fold: nothing settles", LINE, "duration + FixedChoices.splashFoldSettle.toDouble(DurationUnit.SECONDS)", "duration"),
    ("dive: the edge rolls slower", LINE, "curlEnd = 0.26", "curlEnd = 0.27"),
    ("dive: it begins later", LINE, "diveStart = 0.10", "diveStart = 0.11"),
    ("dive: the fold reaches less", LINE, "foldReach = 8.0", "foldReach = 7.0"),
    ("dive: the window's depth stays longer", LINE, "(duration - diveStart) * 0.5", "(duration - diveStart) * 0.6"),
    ("dive: the zoom is even", LINE, "ln(max(layout.zoomEnd, 1.0)) * smooth((t - diveStart) / (duration - diveStart))", "ln(max(layout.zoomEnd, 1.0)) * (t - diveStart) / (duration - diveStart)"),
    ("dive: the grain stays", LINE, "1 - smooth((zoom - 1.2) / 2.3)", "1.0"),
    ("mesh: fewer rings at the rim", LINE, "(i - inside) / (rim - 1)", "(i - inside) / rim"),
    ("mesh: a cell beside the fold bends it", LINE, "min(own[it], min(", "max(own[it], min("),
    ("mesh: the sheet ends within the window", LINE, "radii(hypot(layout.size.width, layout.size.height))", "radii(layout.size.width)"),
    ("turn: the clock starts with the late frame", TURN, "return@guarded draw(0.0)", "began = due; return@guarded draw(0.0)"),
    ("turn: no resting picture at the start", TURN, "if (!isAwake) {", "if (false) {"),
    ("turn: a last picture past the end", TURN, "if (t < length) draw(t) else end(Said.Played)", "draw(t); if (t >= length) end(Said.Played)"),
    ("turn: ready before the picture is there", TURN, "        opened.settle()\n        goOn()\n        says(Said.Ready)", "        says(Said.Ready)\n        opened.settle()"),
    ("turn: who leaves is not heard", TURN, "{ isHalted = true }", "{}"),
    ("turn: left before it began it opens", TURN, "        goOn()\n        val opened", "        val opened"),
    ("turn: left while it opens it makes", TURN, "        screen = opened\n        goOn()", "        screen = opened"),
    ("turn: left in the last step of its making it draws", TURN, "        goOn()\n        draw(0.0)", "        draw(0.0)"),
    ("turn: left in its first picture it is ready", TURN, "        goOn()\n        says(Said.Ready)", "        says(Said.Ready)"),
    ("turn: a figure's steps are not asked", TURN, "open(::goOn)", "open {}"),
    ("turn: what a failed making left stays", TURN, "        screen = opened\n        goOn()\n        figure = make(opened)", "        goOn()\n        figure = make(opened)\n        screen = opened"),
    ("turn: nothing is let go", TURN, "screen?.release()", ""),
    ("turn: it is told before it has let go", TURN, "        screen?.release()\n        screen = null\n        figure = null\n        says(how)", "        says(how)\n        screen?.release()\n        screen = null\n        figure = null"),
    ("turn: every stop is told", TURN, "    private fun end(how: Said) {\n        if (isOver) return\n", "    private fun end(how: Said) {\n"),
    ("turn: it gets ready after its end", TURN, "        if (isOver) return\n        try {", "        try {"),
    ("turn: another frame after the end", TURN, "return !isOver", "return true"),
    ("stage: a layer that is not ready plays", TURN, "isReady.also { if (it) state = State.Playing }", "true.also { state = State.Playing }"),
    ("stage: it plays twice", TURN, "isReady.also { if (it) state = State.Playing }", "isReady"),
    ("stage: ready after its end", TURN, "if (state == State.GettingReady) state = State.Ready", "state = State.Ready"),
    ("stage: the end is told twice", TURN, "        if (isOver) return\n        state = State.Over", "        state = State.Over"),
]

TESTS = {LINE: ["PaperTimelineTests"], TURN: ["PaperTurnTests"]}


if __name__ == "__main__":
    sys.exit(mutants.main(
        "paper-mutants", BREAKS, TESTS, module="ui/design-system", task="testDebugUnitTest",
        sources="ui/design-system/src/main/kotlin/com/plainbrowser/ui/designsystem/", only=["PaperTimelineTests", "PaperTurnTests"],
    ))
