#!/usr/bin/env python3
"""Breaks rules of motion one by one and checks that the tests of :ui:design-system notice each (docs/testing.md).

    scripts/motion-mutants.py [<words of a break's name> ...]    a build job
"""
import pathlib
import sys

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent / "lib"))
import mutants

SPRING, CURVE, MOTION, DRIVER, FRAMES, STAGE, POLICY, FADE = (name + ".kt" for name in
    ("Spring", "Curve", "Motion", "SpringDriver", "FrameDriver", "ViewStage", "MotionPolicy", "Crossfade"))

BREAKS = [
    ("spring: damping without the flat side", SPRING, "if (bounce >= 0) 1 - bounce else 1 / (1 + bounce)", "1 - bounce"),
    ("spring: half the speed it began with", SPRING, "val push = speed - decay * target\n        val left = exp(-decay * seconds)\n        return target", "val push = speed / 2 - decay * target\n        val left = exp(-decay * seconds)\n        return target"),
    ("spring: a swing without its share of the push", SPRING, "push / swing * sin(swing * seconds) - target", "speed / swing * sin(swing * seconds) - target"),
    ("spring: critical as if it had no push", SPRING, "left * (push * seconds - target)", "left * (speed * seconds - target)"),
    ("spring: speed of a swing turned", SPRING, "(swing * target - decay * push / swing)", "(swing * target + decay * push / swing)"),
    ("spring: critical speed without its decay", SPRING, "left * (speed - decay * push * seconds)", "left * (speed - push * seconds)"),
    ("spring: a finger's speed without a limit", SPRING, "(speed / distance).coerceIn(-frequency, frequency) else", "speed / distance else"),
    ("spring: a finger's speed close to the end", SPRING, "if (distance >= 1 && ", "if (distance != 0.0 && "),
    ("spring: a share before the start", SPRING, "if (share <= 0) return ZERO", "if (share < -1) return ZERO"),
    ("spring: a bounce dies away sooner", SPRING, "(abs(target) + abs(speed - decay * target)) / NEAR", "(abs(target) + abs(speed)) / NEAR"),
    ("spring: a bounce over before it began", SPRING, "maxOf(0.0, ln((abs(target) + abs(speed - decay * target)) / NEAR) / decay)", "(ln((abs(target) + abs(speed - decay * target)) / NEAR) / decay)"),
    ("spring: ten minutes at most", SPRING, "MOST_LOOKS = 600", "MOST_LOOKS = 6000"),
    ("spring: a bounce without an end", SPRING, "minOf(Math.round(maxOf(0.0, ln((abs(target) + abs(speed - decay * target)) / NEAR) / decay) * 1e9), MOST_LOOKS * LOOK_EVERY)", "Math.round(maxOf(0.0, ln((abs(target) + abs(speed - decay * target)) / NEAR) / decay) * 1e9)"),
    ("spring: one look is enough", SPRING, " || !isNear(target, speed, look + 1)", ""),
    ("spring: looks at twice the pace", SPRING, "LOOK_EVERY = 100_000_000L", "LOOK_EVERY = 50_000_000L"),
    ("spring: a finger's speed that is none", SPRING, " && !(speed / distance).isNaN()", ""),
    ("curve: no halving at a flat place", CURVE, "if (abs(slope) < 1e-6) return@repeat", "if (abs(slope) < 1e-6) return 0.0"),
    ("curve: x for y", CURVE, "if (abs(miss) < CLOSE) return bezier(t, y1, y2)", "if (abs(miss) < CLOSE) return bezier(t, x1, x2)"),
    ("motion: another time", MOTION, "val cardThrow = Spring(0.3.seconds)", "val cardThrow = Spring(0.31.seconds)"),
    ("motion: a flick without its bounce", MOTION, "if (flicked) sidebarFlicked else sidebarStill", "sidebarStill"),
    ("motion: a share a little off", MOTION, "const val pressScale = 0.97", "const val pressScale = 0.96"),
    ("motion: another curve", MOTION, "Curve(0.4, 0.1, 0.6, 0.95)", "Curve(0.4, 0.0, 0.6, 0.95)"),
    ("motion: an ease of another kind", MOTION, "Fade(privateUncoverDuration, Curve.EaseOut)", "Fade(privateUncoverDuration, Curve.EaseInOut)"),
    ("motion: a delay under a wrong number", MOTION, "val galleryBackdropLeaveDelay = 0.11.seconds", "val galleryBackdropLeaveDelay = 0.12.seconds"),
    ("driver: a finger's last move forgotten", DRIVER, "if (fromFinger) since else now", "now"),
    ("driver: a finger that stood gives its time away", DRIVER, "since > now - LONGEST_STEP && since < now", "since > 0 && since < now"),
    ("driver: rest by its place alone", DRIVER, "&& abs(spring.velocity(target - origin, startSpeed, elapsed)) * maxOf(last - before, SHORTEST_FRAME) / NANOSECONDS <= rest", ""),
    ("driver: rest by its speed alone", DRIVER, "abs(target - next) <= rest && ", ""),
    ("driver: rest by the length of the frame alone", DRIVER, "maxOf(last - before, SHORTEST_FRAME)", "(last - before)"),
    ("driver: rest in its first moment", DRIVER, "if (elapsed > 0 && ", "if ("),
    ("driver: no end by itself", DRIVER, "if (last - start >= length) return finish(target)", ""),
    ("driver: a turn that forgets the speed", DRIVER, "if (velocity.isNaN()) this.velocity else velocity", "if (velocity.isNaN()) 0.0 else velocity"),
    ("driver: a turn that loses time", DRIVER, "beginAt(if (turns) last else if (fromFinger) since else now, isFresh = !turns)", "beginAt(now, isFresh = true)"),
    ("driver: a turn that catches up a stall", DRIVER, "wasRunning && !isHeld && now - last in 0..LONGEST_STEP", "wasRunning && !isHeld && now >= last"),
    ("driver: a turn that waits for the old release", DRIVER, "now - last in 0..LONGEST_STEP", "now - last <= LONGEST_STEP"),
    ("driver: moves under less movement", DRIVER, "if (on.reducesMotion || !on.isShown ||", "if (!on.isShown ||"),
    ("driver: moves where nobody sees it", DRIVER, "if (on.reducesMotion || !on.isShown ||", "if (on.reducesMotion ||"),
    ("driver: a speed without an end", DRIVER, "if (!to.isFinite() || !speed.isFinite()) return", "if (!to.isFinite()) return"),
    ("driver: a target that is none", DRIVER, "if (!to.isFinite() || !speed.isFinite()) return finish(if (to.isFinite()) to else value)", "if (!to.isFinite() || !speed.isFinite()) return finish(to)"),
    ("driver: with such a speed it stays", DRIVER, "return finish(if (to.isFinite()) to else value)", "return finish(value)"),
    ("driver: begins at a number that is none", DRIVER, "if (value.isFinite()) value else 0.0", "value"),
    ("driver: jumps to a number that is none", DRIVER, "fun jump(to: Double) {\n        if (!to.isFinite()) return\n", "fun jump(to: Double) {\n"),
    ("driver: shifts to a number that is none", DRIVER, "fun shift(to: Double) {\n        if (!to.isFinite()) return\n", "fun shift(to: Double) {\n"),
    ("driver: shows a sum that overflowed", DRIVER, "        if (!next.isFinite()) return finish(target)\n", ""),
    ("driver: nowhere to go takes a while", DRIVER, " || (to == value && speed == 0.0)", ""),
    ("driver: the first frame is cut", DRIVER, "waitsForItsFirstFrame = fromFirstFrame && !wasRunning", "waitsForItsFirstFrame = false"),
    ("driver: a late frame is cut out of it", DRIVER, "if (showsAllOfItself && time - before > LONGEST_STEP)", "if (false)"),
    ("driver: a late frame counts for none", DRIVER, "start += time - before - LONGEST_STEP", "start += time - before"),
    ("driver: held, and it moves", DRIVER, "if (isHeld) return show(value)", ""),
    ("driver: let go at once", DRIVER, "beginAt(now + after, isFresh = after == 0L)", "beginAt(now, isFresh = after == 0L)"),
    ("driver: let go twice", DRIVER, "if (!isHeld && start <= now) return\n", "\n"),
    ("driver: a shift that loses its target", DRIVER, "origin += by\n            target += by", "origin += by"),
    ("driver: a shift that jumps", DRIVER, "origin += by\n            target += by", "target += by"),
    ("driver: a stop that tells", DRIVER, "fun stop(): Double {\n        end()", "fun stop(): Double {\n        val ended = completion\n        end()\n        ended?.invoke()"),
    ("driver: an end that does not tell", DRIVER, "ended?.invoke()", ""),
    ("driver: an object for each frame", DRIVER, "        value = next\n", "        value = listOf(next).first()\n"),
    ("frames: a finger's own frame moves it", FRAMES, "if (isFresh && time < start) beginAt(time, isFresh = false)", ""),
    ("frames: every early frame begins it again", FRAMES, "if (isFresh && time < start)", "if (time < start)"),
    ("frames: runs on where nobody sees it", FRAMES, "if (!on.isShown) complete() else {", "run {"),
    ("frames: takes a frame back that comes all the same", FRAMES, "        stage = null\n", "        asked?.cancel(frame)\n        asked = null\n        stage = null\n"),
    ("frames: forgets the frame that comes all the same", FRAMES, "        stage = null\n", "        asked = null\n        stage = null\n"),
    ("frames: asks twice", FRAMES, "if (asked === clock) return\n", "\n"),
    ("frames: waits for the first clock", FRAMES, "if (asked === clock) return\n", "if (asked != null) return\n"),
    ("frames: two clocks at once", FRAMES, "asked?.cancel(frame)", ""),
    ("frames: never says that it is over", FRAMES, "        left.ended()\n", ""),
    ("frames: does not leave the first stage", FRAMES, "            leave()\n            stage = on", "            stage = on"),
    ("frames: a fade with an even pace", FRAMES, "curve.at((last - start).toDouble() / length)", "(last - start).toDouble() / length"),
    ("frames: a fade that ends short", FRAMES, "show?.show(1.0)", ""),
    ("vote: the first end takes it back", STAGE, "if (--askers == 0) setRate(before)", "askers--\n        setRate(before)"),
    ("vote: the second asks over the first", STAGE, "if (askers++ > 0) return\n", "askers++\n"),
    ("vote: back to the default, whatever it was", STAGE, "setRate(before)", "setRate(View.REQUESTED_FRAME_RATE_CATEGORY_DEFAULT)"),
    ("vote: only the usual rate", STAGE, "setRate(View.REQUESTED_FRAME_RATE_CATEGORY_HIGH)", "setRate(View.REQUESTED_FRAME_RATE_CATEGORY_NORMAL)"),
    ("way: never turned", STAGE, "if (isFromTheRight) -distance else distance", "distance"),
    ("fade: a picture while it is held", FADE, "if (isHeld) null else picture()", "picture()"),
    ("fade: a picture after the one before has ended", FADE, "        val old = if (isHeld) null else picture()\n        running[host]?.complete()\n", "        running[host]?.complete()\n        val old = if (isHeld) null else picture()\n"),
    ("fade: the one before stays", FADE, "        running[host]?.complete()\n", ""),
    ("fade: the new look first", FADE, "{ old.show(1 - it) }", "{ old.show(it) }"),
    ("fade: the old look stays whole", FADE, "{ old.show(1 - it) }", "{ }"),
    ("fade: it leaves its picture", FADE, "            old.remove()\n", ""),
    ("fade: a hold ends none", FADE, "for (fade in running.values.toList()) fade.complete()", ""),
    ("fade: a hold inside the changes ends none", FADE, "        if (isHeld) fade.complete()\n", ""),
    ("fade: the hold is over with its turn", FADE, "turns > 0 || now() < until", "turns > 0"),
    ("fade: the hold waits for its turn's end", FADE, "turns > 0 || now() < until", "now() < until"),
    ("fade: a second hold cuts the first", FADE, "until = maxOf(until, now() + duration.inWholeNanoseconds)", "until = now() + duration.inWholeNanoseconds"),
    ("fade: the ground around and never itself", FADE, "generateSequence(from, around)", "generateSequence(around(from), around)"),
    ("policy: paper on a hot phone", POLICY, "heat < PowerManager.THERMAL_STATUS_SEVERE", "heat <= PowerManager.THERMAL_STATUS_SEVERE"),
    ("policy: paper with Battery Saver", POLICY, "!reduces && !savesBattery && heat", "!reduces && heat"),
    ("policy: paper under less movement", POLICY, "!reduces && !savesBattery && heat", "!savesBattery && heat"),
]

# Which classes test the rules of a file.
TESTS = {SPRING: ["SpringDriverTests", "MotionTests"], CURVE: ["MotionTests"], MOTION: ["MotionTests"], DRIVER: ["SpringDriverTests"], FRAMES: ["SpringDriverTests"],
         STAGE: ["MotionPolicyTests", "CrossfadeTests"], POLICY: ["MotionPolicyTests"], FADE: ["CrossfadeTests"]}

if __name__ == "__main__":
    sys.exit(mutants.main("motion-mutants", BREAKS, TESTS, "ui/design-system", "testDebugUnitTest"))
