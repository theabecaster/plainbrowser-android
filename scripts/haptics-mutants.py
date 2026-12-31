#!/usr/bin/env python3
"""Breaks the rules of the haptics one by one, in a copy, and checks that the tests notice each (docs/plan/03, 2.9.15).

scripts/haptics-mutants.py [part of a name ...]

Runs in the job queue. It takes about half a minute for each rule. Exit 1: a broken rule that no test noticed, or a rule whose line is gone.
"""
import pathlib
import sys

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent / "lib"))
import mutants  # noqa: E402

GATE, FIGURE, HAPTICS, THREAD, PLAY = "HapticGate.kt", "HapticFigure.kt", "Haptics.kt", "MotorThread.kt", "MotorPlay.kt"

RULES = [
    ("two for one moment are two", GATE, " || time - last < minimumGap", ""),
    ("the gap has a millisecond more", GATE, "time - last < minimumGap", "time - last <= minimumGap"),
    ("a refusal comes as often as asked", GATE, "if (time - lastNothingThere < nothingThereGap) return false", ""),
    ("a key command is felt", GATE, "if (isSuppressed || ", "if ("),
    ("silence does not nest", GATE, "finally { suppressed-- }", "finally { suppressed = 0 }"),
    ("an error leaves Plain silent", GATE, "try { return body() } finally { suppressed-- }", "return body().also { suppressed-- }"),
    ("an old observer takes away the new one", GATE, "if (observer === mine) observer = null", "observer = null"),
    ("a figure may be a buzz", FIGURE, "taps.size <= MOST_TAPS && ", ""),
    ("a figure's taps may be one event", FIGURE, "next.time - one.time >= FixedChoices.hapticMinimumGap", "true"),
    ("a crackle begins in its middle", FIGURE, "isWhole && ", "false && "),
    ("a whole cue may begin a little late", FIGURE, "isWhole && late > Duration.ZERO", "isWhole && taps.any { it.time < late }"),
    ("a late cue plays what is over", FIGURE, "taps.filter { it.time >= late }", "taps"),
]
PLAYER = [
    ("felt while another app is in front", HAPTICS, "if (!isActive() || isCuePlaying()", "if (isCuePlaying()"),
    ("a tap ends a cue", HAPTICS, "isCuePlaying() || ", ""),
    ("the gate is closed by what a cue keeps silent", HAPTICS, "isCuePlaying() || now() - due > FixedChoices.hapticLatest || !gate.admits(kind)", "!gate.admits(kind) || isCuePlaying()"),
    ("a call that waited is felt late", HAPTICS, "if (late <= FixedChoices.hapticLatest) choose(traits) else null", "choose(traits)"),
    ("a late tap closes the gate", HAPTICS, "now() - due > FixedChoices.hapticLatest || ", ""),
    ("each thread has a deadline of its own", HAPTICS, "motor.play(MotorCall(owner, due)", "motor.play(MotorCall(owner, now())"),
    ("a cue is felt in silence", HAPTICS, "if (!isActive() || gate.isSuppressed) return", "if (!isActive()) return"),
    ("a cue reaches the motor when it is asked for", HAPTICS, "motor.play(call, at = from)", "motor.play(call, at = now())"),
    ("a whole cue is handed over after its start", HAPTICS, "if (cue.isWhole) Duration.ZERO else first.time", "first.time"),
    ("a dropped cue blocks taps", HAPTICS, " && !it.call.isDropped", ""),
    ("a cue goes on after its end was told", HAPTICS, "        motor.end(animation)\n", ""),
    ("the cues after an end are silent", HAPTICS, "        animation = MotorOwner()\n", ""),
    ("a motion that turned back is felt", HAPTICS, "if (owner.isWanted) player.play(", "player.play("),
    ("a figure cannot be taken back", HAPTICS, "fun cancel() { owner.isWanted = false }", "fun cancel() = Unit"),
    ("a figure begins in silence", HAPTICS, "        if (player.gate.isSuppressed) return\n", ""),
    ("nobody asks whether it is still wanted", THREAD, "traits != null && call.owner.isWanted", "traits != null"),
    ("an end takes nothing back", THREAD, "        owner.isWanted = false\n", ""),
    ("the end of cues ends every vibration", THREAD, "if (running === owner) motor.end()", "motor.end()"),
    ("the end of cues ends none", THREAD, "if (running === owner) motor.end()", "Unit"),
    ("a ready-made effect comes early", THREAD, "play.at > Duration.ZERO ->", "play.at < Duration.ZERO ->"),
    ("nobody hears that a call was dropped", THREAD, "call.isDropped = true", "Unit"),
]
MOTOR = [
    ("a gesture and its way back feel the same", PLAY, "HapticKind.Threshold -> Preset.HeavyClick", "HapticKind.Threshold -> Preset.Tick"),
    ("a poor motor buzzes for a soft tap", PLAY, "if (hasOwnEffects) MotorPlay.Ready(Preset.Tick) else null", "MotorPlay.Ready(Preset.Tick)"),
    ("into frameless and back feel the same", PLAY, "if (figure == HapticFigure.Name.FramelessIn) Preset.HeavyClick else Preset.Click", "Preset.Click"),
    ("the crease is no landing", PLAY, "if (isPrivate) Primitive.Click else Primitive.Tick", "Primitive.Tick"),
    ("a primitive is longer than its gap", PLAY, "next.at - one.at >= lengths!!.getValue(one.primitive)", "true"),
    ("a slow motor crackles", PLAY, "    if (lengths!!.getValue(Primitive.Tick) > FixedChoices.hapticMinimumGap) return null\n", ""),
    ("a poor motor's blow comes late", PLAY, " && late - it.time <= FixedChoices.hapticLatest", ""),
    ("a poor motor plays a row", PLAY, "cue.taps.size <= SHORT_CUE && it.strength", "it.strength"),
    ("the mark that lies down is a blow", PLAY, "if (isDull) Primitive.LowTick else Primitive.Click", "Primitive.Click"),
    ("the dive changes its primitive on the way", PLAY, "cue.taps.size <= SHORT_CUE && tap.sharpness < DULL", "tap.sharpness < 0.6"),
    ("a pause forgets the tap before it", PLAY, " - lengths.getValue(before.primitive)", ""),
    ("a late cue keeps its old times", PLAY, "MotorPlay.Tap(tap.time - late, ", "MotorPlay.Tap(tap.time, "),
]
SETS = [
    (RULES, {GATE: ["HapticTests"], FIGURE: ["HapticTests"]}, "core/browser-core", "test", None),
    (PLAYER, {HAPTICS: ["HapticsTests"], THREAD: ["HapticsTests"]}, "ui/design-system", "testDebugUnitTest", None),
    (MOTOR, {PLAY: ["MotorPlayTests", "HapticsTests"]}, "ui/design-system", "testDebugUnitTest", None),
]
if __name__ == "__main__":
    chosen = [s for s in SETS if not sys.argv[1:] or any(word in rule[0] for rule in s[0] for word in sys.argv[1:])]
    sys.exit(max([mutants.main("haptics-mutants", rules, tests, module=module, task=task, sources=sources) for rules, tests, module, task, sources in chosen], default=1))
