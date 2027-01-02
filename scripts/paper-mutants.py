#!/usr/bin/env python3
"""Breaks the paper layer's numbers and its way from getting ready to its end one by one, in a copy, and checks that the tests of :ui:design-system notice
each. What it draws is not here: its tests need a phone.

scripts/paper-mutants.py [part of a name ...]

Runs in the job queue. Exit 1: a broken rule that no test noticed, or a rule whose line is gone. The names begin with fold, dive, rise, pieces, run, picture, turn,
stage or shared.
"""
import pathlib
import sys

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent / "lib"))
import mutants  # noqa: E402

LINE, TURN, LINE_UP, RUN, PICTURE = "PaperTimeline.kt", "PaperTurn.kt", "PaperSplash.kt", "SplashRun.kt", "SplashPicture.kt"

# Name, file, the line as it is, the line broken.
BREAKS = [
    ("fold: its shadow does not come", LINE, "SplashFold.cast(progress, shape), SplashFold.resting(progress)", "SplashFold.cast(progress, shape), 0.0"),
    ("fold: the bend is not told", LINE, "if (progress <= 0) Float.MAX_VALUE.toDouble() else shape.start", "shape.start"),
    ("dive: the dawn opens later", LINE, "1 + 0.3 * smooth(time / 0.22)", "1 + 0.3 * smooth(time / 0.3)"),
    ("dive: the window's depth stays longer", LINE, "(duration - SplashCues.DIVE_MOVES) * 0.5", "(duration - SplashCues.DIVE_MOVES) * 0.6"),
    ("dive: the zoom is even", LINE, "ln(max(end, 1.0)) * smooth((t - SplashCues.DIVE_MOVES) / (duration - SplashCues.DIVE_MOVES))", "ln(max(end, 1.0)) * (t - SplashCues.DIVE_MOVES) / (duration - SplashCues.DIVE_MOVES)"),
    ("dive: the cut edge becomes a rim", LINE, "0.9 / zoom.pow(0.45)", "0.9"),
    ("dive: the grain stays", LINE, "1 - smooth((zoom - 1.2) / 2.3)", "1.0"),
    ("rise: the lit edge stays", LINE, "relief * (1 - leaves * SplashRise.ring(t))", "1.0"),
    ("pieces: the fold comes at once", LINE_UP, "SplashRise.duration + FixedChoices.splashFoldHandoff.toDouble(DurationUnit.SECONDS)", "SplashRise.duration"),
    ("pieces: nothing settles", LINE_UP, "SplashFold.added else", "SplashFold.duration else"),
    ("turn: it does not wait for its time", TURN, "(startsAt ?: due)", "due"),
    ("turn: it draws while it waits", TURN, "if (t < 0) return@guarded", ""),
    ("run: a first frame that never comes keeps it", RUN, "{ if (state == State.Stands) over(SplashEnding.missed) }", "{}"),
    ("run: the app is drawn under the first frame", RUN, "        scene.leaveOutApp()\n", ""),
    ("run: the app is still left out as it moves", RUN, "        drawApp()\n        state = State.Plays\n", "        state = State.Plays\n"),
    ("run: the app is still left out as it goes clear", RUN, "        drawApp()\n        state = State.Fades\n", "        state = State.Fades\n"),
    ("run: the app stays left out after an end before the first frame was seen", RUN, "        drop()\n        drawApp()\n", "        drop()\n"),
    ("run: it waits for a late layer", RUN, "if (answer == PaperAnswer.Plays) Player.Layer else Player.Views", "Player.Layer"),
    ("run: it opens twice", RUN, "        if (isOpen) return\n", ""),
    ("run: a layer that nobody asked ends it", RUN, "state == State.Plays && player == Player.Layer) over(if", "state == State.Plays) over(if"),
    ("run: two touches end it", RUN, "        if (!isOn) return false\n", "        if (state == State.Over) return false\n"),
    ("run: the app is asked inside the touch", RUN, "waiting += later.after(Duration.ZERO, ::open)", "open()"),
    ("run: its end cuts the fade", RUN, "if (state == State.Plays && player == Player.Views) over", "if (player == Player.Views) over"),
    ("run: its hand goes on after a touch", RUN, "        scene.feelNoMore()\n        scene.restApp()\n        // Not", "        scene.restApp()\n        // Not"),
    ("run: its hand goes on after a loss", RUN, "            scene.feelNoMore()\n", ""),
    ("run: the app stays large after a touch", RUN, "        scene.restApp()\n        // Not", "        // Not"),
    ("run: the app stays large when it is left", RUN, "            scene.restApp()\n", ""),
    ("run: who never reports back keeps it", RUN, "        at(first + length + FixedChoices.splashPatience) {", "        if (false) at(first + length + FixedChoices.splashPatience) {"),
    ("run: it is given up before its end", RUN, "first + length + FixedChoices.splashPatience", "first + length / 2"),
    ("run: it is over twice", RUN, "        if (state == State.Over) return\n", ""),
    ("run: its timers go on after its end", RUN, "        drop()\n        drawApp()\n", "        drawApp()\n"),
    ("run: what was ended before the first frame is shown", RUN, "        if (state != State.Undecided) return false\n", ""),
    ("run: nobody ends it before the first frame", RUN, "return true.also { over(SplashEnding.skipped) }", "return false"),
    ("run: the app never settles", RUN, "        at(dive + SplashCues.DIVE_MOVES.seconds, scene::settleApp)\n", ""),
    ("run: the layer plays unseen", RUN, "if (player == Player.Layer) scene.layerShows() else scene.viewsPlay(first)", "if (player != Player.Layer) scene.viewsPlay(first)"),
    ("run: it does not open when it is left", RUN, "        open()\n        scene.gone(how)", "        scene.gone(how)"),
    ("picture: a place left of the window is cut towards zero", PICTURE, "floor(at + 0.5).toFloat()", "(at + 0.5).toInt().toFloat()"),
    ("picture: it fades over the whole dive's end", PICTURE, "val way = PaperDive.duration - SplashCues.DIVE_MOVES", "val way = PaperDive.duration"),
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
    ("stage: a layer that is not ready plays", TURN, "State.GettingReady -> PaperAnswer.Late", "State.GettingReady -> PaperAnswer.Plays"),
    ("stage: a lost one is said to be late", TURN, "State.Playing, State.Over -> PaperAnswer.Failed", "State.Playing, State.Over -> PaperAnswer.Late"),
    ("stage: it plays twice", TURN, "PaperAnswer.Plays.also { state = State.Playing }", "PaperAnswer.Plays"),
    ("shared: the first that lets go frees it", TURN, "if (left.decrementAndGet() == 0) free()", "if (left.decrementAndGet() == 1) free()"),
    ("stage: ready after its end", TURN, "if (state != State.GettingReady) return\n        state = State.Ready", "state = State.Ready"),
    ("stage: the end is told twice", TURN, "        if (isOver) return\n        state = State.Over", "        state = State.Over"),
]

TESTS = {LINE: ["PaperTimelineTests"], LINE_UP: ["PaperTimelineTests"], TURN: ["PaperTurnTests"], RUN: ["SplashRunTests", "SplashWalkTests"], PICTURE: ["PaperTimelineTests"]}


if __name__ == "__main__":
    sys.exit(mutants.main(
        "paper-mutants", BREAKS, TESTS, module="ui/design-system", task="testDebugUnitTest",
        sources="ui/design-system/src/main/kotlin/com/plainbrowser/ui/designsystem/", only=["PaperTimelineTests", "PaperTurnTests", "SplashRunTests", "SplashWalkTests"],
    ))
