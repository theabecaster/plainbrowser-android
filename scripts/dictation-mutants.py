#!/usr/bin/env python3
"""Breaks the rules of dictation one by one, in a copy, and checks that the tests notice each: which words stay, when it ends, what a tap is told, who may ask, and which calls of a recogniser count.

scripts/dictation-mutants.py [part of a name ...]

Runs in the job queue. Exit 1: a broken rule that no test noticed, or a rule whose line is gone.
The names begin with the part they belong to (words, clock, door, language, speech), to run one alone.
"""
import pathlib
import sys

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent / "lib"))
import mutants  # noqa: E402

WORDS, CLOCK, DOOR, PHONE, SPEECH = "DictationTranscript.kt", "FieldDictation.kt", "DictationAsk.kt", "OnPhoneSpeech.kt", "AndroidSpeech.kt"

# Name, file, the line as it is, the line broken.
RULES = [
    ("words: those before a pause go", WORDS, "if (afterPause && !runsOn(said, current)) settle()", ""),
    ("words: a repeat after a pause is said twice", WORDS, "afterPause && !runsOn(said, current)", "afterPause"),
    ("words: the end of an utterance is not noted", WORDS, "if (endsUtterance) settle()", ""),
    ("words: the recogniser before is forgotten", WORDS, "        kept = text\n", "        kept = \"\"\n"),
    ("words: one word moved counts as new", WORDS, "maxOf(inPlace, same(new.drop(1), old), same(new, old.drop(1)))", "inPlace"),
    ("words: Chinese gets spaces", WORDS, "if (text.isEmpty() || (hasNoSpaces(text.codePointBefore(text.length)) && hasNoSpaces(part.codePointAt(0))))", "if (text.isEmpty())"),
]
LISTENING = [
    ("clock: a recogniser that ends ends it all", CLOCK, "&& shortParts < 2", "&& false"),
    ("clock: one that ends at once is started for ever", CLOCK, "&& shortParts < 2", "&& true"),
    ("clock: a repeated word holds it open", CLOCK, "if (!isListening || transcript.words == words) return", "if (!isListening) return"),
    ("clock: a nudge after the first word", CLOCK, "if (hasHeard || isNudged) after", "if (isNudged) after"),
    ("clock: the nudge makes it longer", CLOCK, "after(FixedChoices.dictationQuietEnd - FixedChoices.dictationNudge)", "after(FixedChoices.dictationQuietEnd)"),
    ("clock: the words of a run that is over come in", CLOCK, "override fun heard(text: String, endsUtterance: Boolean) { if (isOurs) hear", "override fun heard(text: String, endsUtterance: Boolean) { if (true) hear"),
    ("clock: an end is not told", CLOCK, "if (byItself) window.endedByItself()", ""),
    ("clock: a field that closes under Android's question ends it", CLOCK, "fun closes() { if (asking == Asking.No) stop() }", "fun closes() { stop() }"),
    ("clock: what is done before the question is there counts for nothing", CLOCK, "    fun stop() {\n", "    fun stop() {\n        if (asking != Asking.No) return\n"),
    ("clock: a tap that waited begins again", CLOCK, "        isTapWaiting = false\n        isListening = true\n", "        isListening = true\n"),
    ("clock: a failure after words is told", CLOCK, "if (hasHeard) return finish(byItself = true)", ""),
    ("clock: a permission taken away is no word", CLOCK, "SpeechEnd.NoPermission -> fail(DictationNotice.Off)", "SpeechEnd.NoPermission -> finish()"),
    ("clock: a no just given is told", CLOCK, "DictationDoor.Verdict.Refused -> finish()", "DictationDoor.Verdict.Refused -> fail(DictationNotice.Off)"),
    ("clock: an Allow does not bring the field back", CLOCK, "            window.allowed()\n", ""),
    ("clock: a tap that waited is lost", CLOCK, "if (isTapWaiting) act()", ""),
    ("clock: a phone that does not answer holds the tap", CLOCK, "endWait = after(FixedChoices.dictationAnswerWait) { answered(SpeechAnswer.Unsaid) }", "endWait = null"),
    ("clock: a late answer counts", CLOCK, "if (mine != question) return", ""),
    ("clock: a download that died is never looked at again", CLOCK, "fun look() { if (support != Support.Ready && ", "fun look() { if (support != Support.Ready && support != Support.Comes && "),
    ("clock: one that cannot be stopped listens", CLOCK, "canBeStopped get() = isInUse && window.showsStop", "canBeStopped get() = isInUse"),
    ("clock: it begins in a window that is not in use", CLOCK, "canBeStopped get() = isInUse && window.showsStop", "canBeStopped get() = window.showsStop"),
    ("clock: it goes on in a window that is not in use", CLOCK, "        if (!isInUse) return closes()\n", "        if (!isInUse) return\n"),
    ("clock: a covered stop button ends nothing", CLOCK, "if (listening != null && !window.showsStop) stop()", ""),
    ("clock: an Allow does not wait for the window", CLOCK, "if (isInUse) return goesOn()", "if (isListening) return goesOn()"),
    ("clock: a tap that is over still brings its question", CLOCK, "if (mine != run || !isListening) return false\n", ""),
    ("clock: the question of a tap before ends that of this one", CLOCK, "if (mine == run && asking == Asking.Up) asking", "if (asking == Asking.Up) asking"),
    ("clock: what is typed after the Allow is replaced", CLOCK, "asking = if (isInUse) Asking.No else Asking.Returning }", "Unit }"),
    ("clock: so it is once the window is back", CLOCK, "        if (asking == Asking.Returning) asking = Asking.No\n", ""),
    ("clock: a field that closes on the way back ends it", CLOCK, "if (isInUse) Asking.No else Asking.Returning", "Asking.No"),
    ("clock: the phone is asked while it has not answered", CLOCK, "!isListening && endWait == null) ask()", "!isListening) ask()"),
    ("clock: a tap that is covered still asks", CLOCK, "                if (!canBeStopped) {\n                    finish()\n                    return false\n                }\n", ""),
    ("clock: a covered tap asks the phone", CLOCK, "        window.changed()\n        if (!canBeStopped) return finish()\n", "        window.changed()\n"),
    ("clock: the wait for the window ends what listens", CLOCK, "            whenInUse = null\n            endReturn?.invoke()\n", "            whenInUse = null\n"),
    ("clock: the wait for the window outlives the tap", CLOCK, "        whenInUse = null\n        endReturn?.invoke()\n        endReturn = null\n        endQuiet", "        whenInUse = null\n        endReturn = null\n        endQuiet"),
    ("clock: an Allow waits for ever", CLOCK, "endReturn = after(FixedChoices.dictationAnswerWait) { stop() }", "endReturn = null"),
    ("clock: a late no takes the stop button away", CLOCK, "if (isListening) Microphone.Listening else if (support == Support.None) Microphone.None else Microphone.Resting",
     "if (support == Support.None) Microphone.None else if (isListening) Microphone.Listening else Microphone.Resting"),
    ("clock: one that listens is downloading", CLOCK, "support == Support.Comes && !isListening", "support == Support.Comes"),
    ("clock: a window that has gone is held", CLOCK, "for (end in listOf(endWait, endAsk, endDownload)) end?.invoke()", ""),
    ("clock: a download of which nothing is heard is under way for ever", CLOCK, "OnPhoneSpeech.Download.Unheard -> look()", "OnPhoneSpeech.Download.Unheard -> Unit"),
    ("clock: a download that failed is not told", CLOCK, "if (isTapOpen) window.tell(DictationNotice.Unavailable)", ""),
]
ASKING = [
    ("door: a policy is a no of the person's", DOOR, "AccessState.BLOCKED_BY_POLICY -> Verdict.Restricted", "AccessState.BLOCKED_BY_POLICY -> null"),
    ("door: a no for good is not asked again", DOOR, "AccessState.NEVER_ASKED, AccessState.DENIED, AccessState.DENIED_FOR_GOOD, AccessState.SWITCHED_OFF -> null",
     "AccessState.DENIED_FOR_GOOD -> Verdict.Off\n        AccessState.NEVER_ASKED, AccessState.DENIED, AccessState.SWITCHED_OFF -> null"),
    ("door: a no that nobody saw is silent", DOOR, "if (wasShown) Verdict.Refused else Verdict.Off", "Verdict.Refused"),
    ("door: a tap that is over still asks", DOOR, "if (!question.mayCome()) return null\n", "val _ = question.mayCome()\n"),
    ("door: another question's place counts as a no", DOOR, "if (how == BrowserActivity.Asked.Nobody) return@withContext Verdict.Unavailable\n", ""),
    ("door: an answer whose window has gone is lost", DOOR, "withContext(NonCancellable)", "withContext(kotlin.coroutines.EmptyCoroutineContext)"),
    ("door: a window that has gone gets its answer", DOOR, "            ensureActive()\n", ""),
    ("door: nobody hears that the question is over", DOOR, "            question.isOver()\n", ""),
]
LANGUAGE = [
    ("language: another region first", PHONE, "same.firstOrNull { Locale.forLanguageTag(it).country == wanted.country } ?: same.firstOrNull()", "same.firstOrNull()"),
    ("language: another region is none", PHONE, " ?: same.firstOrNull()", ""),
    ("language: both ways to write Chinese are one", PHONE, 'if (of.script == "Hant" || (of.script.isEmpty() && of.country in TRADITIONAL)) "zh-Hant" else "zh-Hans"', '"zh"'),
]

CALLS = [
    ("speech: a late word counts", SPEECH, "if (isOpen) to?.heard(words, endsUtterance)", "to?.heard(words, endsUtterance)"),
    ("speech: a part ends twice", SPEECH, "                if (!isOpen) return\n                isOpen = false\n", "                isOpen = false\n"),
    ("speech: the recogniser before stays", SPEECH, "            part?.close()\n            // It may", "            // It may"),
    ("speech: the sound is not given back", SPEECH, "            main.launch(turn) { if (hasSound) sound.giveBack() }\n", ""),
    ("speech: a sound that was never taken is given back", SPEECH, "{ if (hasSound) sound.giveBack() }", "{ sound.giveBack() }"),
    ("speech: it listens to the silence of a call", SPEECH, "recogniser = if (isFree) phone.recogniser() else null", "recogniser = if (isFree) phone.recogniser() else phone.recogniser()"),
    ("speech: music goes low for a call", SPEECH, "            if (sound.isCall()) return false\n", ""),
    ("speech: a call that comes meanwhile is missed", SPEECH, "            return !sound.isCall()\n", "            return true\n"),
    ("speech: the sound is taken again after a pause", SPEECH, "            if (!hasSound) {\n", "            run {\n"),
    ("speech: a call over another device is none", SPEECH, "AudioManager.MODE_CALL_REDIRECT, ", ""),
    ("speech: it begins after its end", SPEECH, "if (isOver || part?.isOpen == true) return", "if (part?.isOpen == true) return"),
    ("speech: the last recogniser stays bound", SPEECH, "            part?.close()\n            part = null\n", "            part = null\n"),
    ("speech: the one that brought a language stays bound", SPEECH, "            recogniser?.letGo()\n            recogniser = null\n            for", "            for"),
    ("speech: a language that came is never asked for again", SPEECH, "            downloads -= language\n", ""),
    ("speech: a call does not end it", SPEECH, "phone.sound(::taken)", "phone.sound { }"),
    ("speech: two windows listen", SPEECH, "        now?.taken()\n", ""),
    ("speech: a language is brought twice", SPEECH, "if (running != null) running.joins(told)", "if (running != null && language.isEmpty()) running.joins(told)"),
    ("speech: a silent download is held for ever", SPEECH, "                over(Download.Unheard)\n", ""),
    ("speech: a download that goes on is given up", SPEECH, "recogniser?.bring(language, ::isAlive, ::over)", "recogniser?.bring(language, { }, ::over)"),
    ("speech: one that fails as it begins is not given back", SPEECH, "            part = Part()\n            part?.start(isFree)", "            part = Part().also { it.start(isFree) }"),
    ("speech: what cannot be given back stops the rest", SPEECH, "{ try { destroy() } catch (_: RuntimeException) { } }", "{ destroy() }"),
    ("speech: a service that does not answer stays bound", SPEECH, "FixedChoices.dictationAnswerWait * 5", "FixedChoices.dictationAnswerWait * 50"),
    ("speech: a window that has gone is held", SPEECH, "fun drop() { to = null }", "fun drop() = Unit"),
]

# The rules, the tests of each file, the module, its task, and the classes that run.
SETS = [
    (RULES, {WORDS: ["DictationTranscriptTests"]}, "core/browser-core", "test", ["DictationTranscriptTests"]),
    (LISTENING, {CLOCK: ["FieldDictationTests"]}, "ui/shell", "testDebugUnitTest", ["FieldDictationTests"]),
    (ASKING, {DOOR: ["DictationAskTests"]}, "app", "testDevBrowserDebugUnitTest", ["DictationAskTests"]),
    (LANGUAGE, {PHONE: ["SpeechLanguageTests"]}, "platform/android", "testDebugUnitTest", ["SpeechLanguageTests"]),
    (CALLS, {SPEECH: ["AndroidSpeechTests"]}, "platform/android", "testDebugUnitTest", ["AndroidSpeechTests"]),
]

if __name__ == "__main__":
    # A set of which no name was asked for has nothing to do.
    chosen = [s for s in SETS if not sys.argv[1:] or any(word in rule[0] for rule in s[0] for word in sys.argv[1:])]
    sys.exit(max([mutants.main("dictation-mutants", rules, tests, module, task, only=only) for rules, tests, module, task, only in chosen], default=1))
