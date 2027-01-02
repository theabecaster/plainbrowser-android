# Perf log

One row per run of `scripts/perf-gate.sh` (Target `device`), two per A/B of two commits (`sim-ab`, an emulator). The scripts append them. The columns
are the iOS log's, plus Launch display and Warm display (`launchDisplayMs`, `launchWarmMs`, plan 01, 2.13); the lint compares them with `perf/budgets.json`. "not built": the step
that brings the interaction is not done, and Result says how many of all metrics were measured. OS holds the build's fingerprint: only rows of the same one are compared.

**The first numbers of Plain itself** (2026-12-29, `devBrowserBenchmark` on the Pixel, the bare window of A1.3: an address field and one button, no page, no tabs).

| | Plain on the Pixel | A second run | The iPhone's log at the pin (`3c617c6c9`) |
|---|---|---|---|
| Cold start | 142.5 ms to the first frame | 141.4 ms | 318 ms until it answers, 230.2 ms until the last tab's picture stands (2026-12-21, `96a25589f`) |
| Warm start, the process alive | 46.6 ms to the first frame | 47.0 ms | none |

These do not compare. It is another phone. Plain's window is almost empty, while the iPhone's shows a whole browser. The iPhone counts from `main()`; Android counts from the
tap, so the making of the process is in it. The iPhone's twins are `launchMs` and `lastTabMs`, and both wait for P3-14.
The A/A of that build on the phone: no difference after 5 rounds, cold -0.1 ms and warm +0.5 ms, each within 8.2 ms with 95% confidence, under the margin of 8.3 ms. So a change smaller than
one frame at 120 Hz cannot be shown yet.
What the main thread does in a cold start: `bindApplication` 18 to 20 ms, of which 9 ms open the APK's code; the making of `BrowserActivity` (`performCreate`) 18 ms inside a block of 26 to 28 ms; the
first layout and drawing 22 ms. The last two are ours and longer than the 16.6 ms that plan 01, 2.3, means to hold a start to. What of it was cured stands under "The start in detail".

Those two runs were warmed up by Macrobenchmark itself, which a build with an engine cannot do. The table below begins with the first run that `Journeys` warmed up by hand. In the run of `5122bf43`
the process of Plain Preview lay in memory, not in front. A run just before it gave 144.0 ms cold and does not count: other `adb` commands reached the phone meanwhile.

**A page under a flick** (2026-12-29, `devBrowserBenchmark` on the Pixel, WebView 159, `scripts/perf-phone.sh <folder> scroll`): 0.00 ms/s of hitches in each of five runs, 166 frames in a flick, one every
8.3 ms. The page is the test server's `/place/text`, 70 long paragraphs, with all of Plain's page scripts in it. As on the iPhone it is one fast flick until the page rests, and hitch time by a second in motion. The iPhone
takes an article of Wikipedia from the network and Apple's own metric. What the page has not drawn yet when it comes into sight counts on neither. A run on another maker's phone is still to come.

**What asking for folds costs a cold start (W1)** (2026-12-31, `9f2ec9fb`, `devBrowserBenchmark` on the Pixel, which has no hinge): three builds by turns, 20 cold starts each. Medians to the
first frame: without the layout by folds 160.3 ms, with it and asked after the first frame 158.9 ms, asked as the window is made 164.2 ms. Asking early costs 4.0 ms (95%: -0.5 to 8.9); the layout
itself shows no cost (-0.2 ms, 95%: -5.6 to 5.3). So only a phone that says it has a hinge is asked early (`decisions.md`, "The window's input").

**The search's motions (SP-7, SP-10)** (2026-12-30, `d847c56e`, `devBrowserBenchmark` on the Pixel at 120 Hz, `scripts/perf-phone.sh <folder> search`, then `searchHeld`): three runs of each, with the keyboard and
ten made-up rows. The mark is `frameOverrunMs` 0 or less at P99.

| Motion | Frames | P99 against the deadline | The latest frame | Late | Hitches |
|---|---|---|---|---|---|
| Opening | 150 | -7.3 ms | -7.2 ms | 0 | 0.0 ms/s |
| Opening while a page arrives | 213 | -3.6 ms | -1.2 ms | 0 | 0.0 ms/s |
| Closing | 138 | -5.5 ms | -3.1 ms | 0 | 0.0 ms/s |
| The control: opening with the main thread held for four frames | | | +24.7 ms | seen | 35.4 ms/s |

The same on the same phone and day with `62891c7d`, which also measures the drag under a finger:

| Motion | Frames | P99 against the deadline | The latest frame | Late | Hitches |
|---|---|---|---|---|---|
| Opening | 210 | -5.5 ms | -4.0 ms | 0 | 0.0 ms/s |
| Opening while a page arrives | 303 | -4.8 ms | -1.0 ms | 0 | 0.0 ms/s |
| Closing | 133 | -1.9 ms | -0.1 ms | 0 | 0.0 ms/s |
| Dragging | 554 | -4.8 ms | -2.2 ms | 0 | 0.0 ms/s |
| The control: opening with the main thread held for four frames | | | +25.2 ms | seen | 24.9 ms/s |

The closing keeps the mark with 3.6 ms less room at P99 than before. Both frames that say so are the first two of one of its three runs, which began 6.0 and 7.2 ms late: the main thread was still at the tap. The search closes as the finger lifts, as on the iPhone; before, it closed as the finger came down. By then the main thread is on a slow core, and the tap's work takes 11 to 13 ms, not 3 to 7. Without the first two frames of each run P99 is -6.5 ms, before -7.0. `perf_rules.py` tells those two apart for every motion that begins with a tap.

What the closing lost and has back (2026-12-31, the same phone, the builds by turns, three or six runs of each in a visit):

| Build | Visit | Frames | P99 against the deadline | The latest frame | Late |
|---|---|---|---|---|---|
| `ec0205a7`, no profile of the search | 1 | 278 | -2.5 ms | +1.6 ms | 1 |
| `cddec28a`, with one | 1 | 272 | -4.0 ms | +1.9 ms | 1 |
| `829751cd`, the same app | 2, first | 140 | -2.4 ms | +0.2 ms | 1 |
| `829751cd` | 3, second | 138 | -0.8 ms | -0.7 ms | 0 |
| `3e65b06d`, glass listens while its window shows | 2, second | 137 | -5.4 ms | -4.5 ms | 0 |
| `3e65b06d` | 3, first | 134 | -4.9 ms | -4.2 ms | 0 |

The bar's glass signed off as the search covered it and signed up again in the closing. In the traces of `829751cd` its questions to the phone stand at the end of the tap's work (0.8 to 6.6 ms), and the signing up (2.9 to 5.1 ms) ends 0.1 to 1.8 ms before the second frame. In the 18 traces of `3e65b06d` neither stands anywhere. The recorded profile brought nearly nothing here: without the
first two frames of each run P99 is -7.0 ms without it and -6.7 ms with it.

Beside all of these visits, `d847c56e` and `62891c7d` included, an old trace recorder and a trace reader of a cut-off run were still running on the phone. All builds had them alike, so the comparisons hold; the
absolute numbers may be a little better without them.

**The first opening after an installation** (2026-12-31, the same phone, without that recorder; `f5da13fc` before the drawings ahead, `7de4527a` with them; the store of GPU programs emptied before each run). Two visits, the builds in one order and
then in the other, three runs of each case in each visit:

| Case | Build | Frames | P99 against the deadline | The latest frame | Late |
|---|---|---|---|---|---|
| First, tapped at once | `f5da13fc` | 245 and 239 | +2.0 and +2.7 ms | +7.8 and +3.9 ms | 5 and 3 |
| First, once the drawings are made | `7de4527a` | 189 and 177 | -6.8 and -7.2 ms | -4.3 and -6.3 ms | 0 and 0 |
| First, tapped at once | `7de4527a` | 227 and 239 | +5.5 and +16.1 ms | +7.7 and +37.4 ms | 5 and 6 |
| First, in the process after the one that made them | `7de4527a` | 193 | -6.6 ms | -6.5 ms | 0 |
| Later | `f5da13fc` | 193 and 188 | -5.7 and -5.4 ms | -5.4 and -4.9 ms | 0 and 0 |
| Later | `7de4527a` | 188 and 190 | -6.6 and -5.6 ms | -6.1 and -4.7 ms | 0 and 0 |
| Closing | `f5da13fc` | 124 and 124 | -5.0 and -4.4 ms | -3.9 and -3.3 ms | 0 and 0 |
| Closing | `7de4527a` | 129 and 132 | -5.8 and -4.8 ms | -5.1 and -1.1 ms | 0 and 0 |

Tapped at once, each run of both builds makes the same number of programs in the motion, three. Together they take 17.8 to 21.3 ms in the six runs of `f5da13fc` and 16.2 to 35.4 ms in the six of `7de4527a`. The frame that was 37.4 ms late had two reasons:
the main thread waited 23.6 ms for the system's answer to `getWindowInsets`, and the next program took 17.9 ms. The older build makes that call in the opening too (3.6 and 6.3 ms in two of its runs). Six runs a side do not tell whether the
longer times are chance.

A first launch, which shows the search without its motion, makes eight programs in each of three starts of both builds. The last is ready 47 to 59 ms before the splash uncovers the window with `f5da13fc`, and 55 to 57 ms with `7de4527a`; the keyboard moves after that.

Memory after a start is the same with both: 96.0 to 96.6 MB. After the drawings `7de4527a` holds 57.9 MB, whether it made them just now with an empty store (one run of three read 96.2), again with a warm store (57.9 to 58.0), or not at all because of the note (57.7 to 57.9).

**The card with iOS's corners makes no program of its own in the opening** (2026-12-31, emulator, API 37.2, one trace a case; the old round card beside it). GPU programs made after the tap, once the drawings are made:

| Case | The round card | `73477d85`, the new card | `0b101d70`, with what the field cuts drawn ahead |
|---|---|---|---|
| Light, night, private, each with OpenGL; light and private with Vulkan | 0 | 1 each | 0 |
| A long address, OpenGL | 0 | 2 | 0 |
| Control: tapped before the drawings are made | 12 | 11 | 10 |

**Its frames on the Pixel are no worse than the round card's** (`7d24810d` against the same commit with the round card, `devBrowserBenchmark`, one visit in the order old, new, new, old, old, new, three runs a turn). Late against each frame's own deadline:

| Motion | Card | Frames | P95 of the three turns | P95 of all | The latest frame | Late |
|---|---|---|---|---|---|---|
| Opening | round | 553 | -7.4, -7.3, -7.4 ms | -7.4 ms | +0.9 ms | 1 |
| Opening | new | 569 | -8.0, -7.4, -7.4 ms | -7.5 ms | -4.4 ms | 0 |
| Drag | round | 1614 | -6.6, -6.5, -6.1 ms | -6.4 ms | +2.1 ms | 2 |
| Drag | new | 1608 | -6.8, -6.5, -6.6 ms | -6.6 ms | +0.4 ms | 1 |

The rule was set before the numbers: P95 and the late frames not worse than the round card's by more than its own three turns lie apart, with a floor of 0.5 ms and three frames. On an emulator the same comparison says nothing: there the Play Store updated apps in the middle of it, and single drags of both cards were hundreds of milliseconds late.

The first opening after an installation is a number of its own (`docs/testing.md`), and it is late:

| Opening | Build | Frames | P99 against the deadline | The latest frame | Late |
|---|---|---|---|---|---|
| The first | `829751cd` | 228 and 209 | +2.5 and +2.0 ms | +12.0 ms | 11 |
| The first | `3e65b06d` | 208 and 210 | +4.4 and +2.2 ms | +8.9 ms | 8 |
| Later ones | `829751cd` | 193 and 196 | -6.3 and -6.6 ms | -6.0 ms | 0 |
| Later ones | `3e65b06d` | 196 and 193 | -6.8 and -5.6 ms | -2.0 ms | 0 |

In each first opening the phone's drawing thread makes three GPU programs that its store does not have yet (1.9 to 18.3 ms each). A later opening makes none.

Whether an app can say that work is coming (read, not tried): only in the NDK and from API 36, `APerformanceHint_notifyWorkloadSpike` and `…Increase`
([performance_hint.h](https://android.googlesource.com/platform/frameworks/native/+/refs/heads/main/include/android/performance_hint.h)), and Android limits how often. The public
[`PerformanceHintManager.Session`](https://developer.android.com/reference/android/os/PerformanceHintManager.Session) has no such call. HWUI has a session with the main thread in it and sends a hint when
a frame is asked for after 100 ms without one ([HintSessionWrapper.cpp](https://android.googlesource.com/platform/frameworks/base/+/refs/heads/main/libs/hwui/renderthread/HintSessionWrapper.cpp)); a tap that asks late in its own work gets it late.

On the emulator at 60 Hz the same build missed the mark: P99 +6.6, +4.2 and +6.0 ms, 11 of 217 frames late, with no frame of the main thread longer than 5.9 ms. So on an emulator these motions are watched, and the
mark is judged on a phone. The rows are made up until P3-09 has those of the store; then the same measurement runs again.

**The field: the tap to the keyboard at rest, and a letter to its rows** (2026-12-31, `0c945e5b`, `devBrowserBenchmark` on the Pixel, `scripts/perf-phone.sh <folder> typing`, five runs each):

| Number | Middle | Range | Target | Limit |
|---|---|---|---|---|
| `focusMs` | 300.1 ms | 298.9 to 317.7 ms | 510 ms | 600 ms |
| `suggestionsMs` | 3.4 ms | 2.7 to 5.4 ms | 8.3 ms | 50 ms |

The keyboard begins to rise after 98 ms and takes 206 to 213 ms, which is Android's own motion. The history holds two pages, so neither number says anything about a large one. `suggestionsMs` ends when the rows are handed to the list, one frame before they are drawn.

**The next page after a tapped link** (2026-12-30, `devBrowserBenchmark` on the Pixel, WebView 159, `scripts/perf-phone.sh <folder> linkPaint`): 108.6 ms from the finger that leaves the link until the page's first
paint, the middle of five runs from 83.6 to 132.9 ms. That is over the target of 100 ms and under the limit of 200 ms. The reader is proved: with a text that comes 300 ms late it says 278 ms more. The iPhone's log has
about 55 ms, on a simulator, so the two do not compare. What the time is made of has not been looked at yet.

**A profile with a name of its own against the engine's default one** (2026-12-30, on the Pixel, a debug test app, 15 pairs of cold starts that took turns; medians). The difference counts, not the time itself.

| | Default | Named | Middle of the differences | Named faster in |
|---|---|---|---|---|
| Engine | 95.0 ms | 99.6 ms | +7.1 ms, undecided | 7 of 15 |
| View | 19.5 ms | 31.2 ms | +11.3 ms | 1 of 15 |
| Page | 94.4 ms | 91.1 ms | -6.0 ms | 13 of 15 |
| To the first page | 212.7 ms | 223.6 ms | +9.1 ms | 5 of 15 |

Plain takes the named one (`docs/decisions.md`). Step 7.6 tries to win the view's part back.

**The gate to a profile (7.6, 2026-12-30). Emulator, debug, WebView 149:** good for comparing the columns, not for budgets. Milliseconds.

| | Value | Runs |
|---|---|---|
| One old profile is deleted, the main thread held: empty | 1.1, 1.7 | 2 |
| The same with 50 MB in it | 8.3 | 1 |
| A new tab on a page that draws all the time, the main thread held: a view is ahead | 6.0 to 8.8 | 6 |
| The same, the second quick one, no view ahead yet | 12.4 to 16.0 | 6 |

Cold start with a whole list, medians of 7 starts each that took turns; a round before them does not count.

| | Engine's start | Gate | Engine's start to the first view |
|---|---|---|---|
| No gate, the name known | 102.1 | 0 | 201.2 |
| With the gate | 100.3 | 13.3 | 206.2 |
| With the gate, its note read beside the engine's start. **Tried and dropped** | 109.4 | 1.8 | 210.3 |

What the early read takes off the gate comes back in the engine's start, and the whole is no shorter.

**The same on the Pixel** (`devBenchmark`, Android 17, compiled with its profile; 12 pairs that took turns, a whole list, young marks). Medians in ms; the difference is the middle of the pairs.

| | With the gate | Name known, no gate | Difference (smallest, largest) |
|---|---|---|---|
| Process to the engine being asked for, after the first frame | 87.7 | 89.0 | 0.0 (-10.0, +12.4) |
| Engine's start | 88.8 | 84.9 | +1.0 (-5.8, +15.3) |
| Gate | 2.3 | 0 | +2.3 (+1.1, +4.7) |
| To the first load | 30.9 | 30.6 | -0.2 (-13.6, +8.4) |
| Process to the first load | 211.0 | 204.3 | -0.2 (-17.7, +23.3) |

The very first start after the install, once: gate 145.8 of 374.3. The second: 2.5 of 264.5.

**How long the engine's start takes to answer (2026-12-31). Emulator with 6 cores, benchmark build, WebView 149:** it is what `engineStartLimit` (15 s) is measured against. Milliseconds from asking to the answer, one number per start, two runs.

| Start | Answer after |
|---|---|
| The very first after the install | 238, 491 |
| The second | 155, 180 |
| Ordinary | 61 to 116 |
| Ordinary, right after WebView was installed anew (the same version) | 58, 66, 78 |
| Every core overloaded | 563 to 959 |
| Every core overloaded, right after WebView was installed anew | 774, 864 |

Not measured: a weak phone, and an update to another version of WebView.

**The start in detail (SP-4, 2026-12-29).** On the Pixel, 10 cold starts a half, the second half in the reversed order; medians. Two clocks: **own** runs from the first line of `PlainApplication` to the
first frame, **Android's** from the start to the first drawing, with the making of the process. "After an install" is what Macrobenchmark's COLD measures: before each start it drops the phone's file cache and the app's
stored GPU programs. "Everyday" keeps both. Rows of different tables were made at different times and are not compared. Plain Preview did not run in any part from the second table on; before that nobody had looked.

*After an install, warmed up by Macrobenchmark, the window of A1.3 without an engine:*

| What starts | Own | Android's | Starts |
|---|---|---|---|
| Bare window: an Activity with one empty view. The floor | 35.9 | 117.9 | 20 |
| Reference: a field with the keys and two buttons in Android's own look. No floor: it wears what Plain does not | 63.5 | 146.9 | 20 |
| Plain's window | 57.9 | 141.8 | 30 |
| The same without Android's line under the field (kept) | 51.1 | 134.0 | 30 |
| Paper filled in another way | 56.6 | 140.8 | 20 |
| The field made after the frame | 51.2 | 135.2 | 30 |
| All three | 49.5 | 134.4 | 20 |

*The two ways to warm up, on the bare window, old, new, new, old:* old 34.6 and 113.8, new 35.9 and 118.2 (20 starts each). Within one frame of 8.3 ms; 4 ms cannot be ruled out.

*Everyday, warmed up by hand, with the engine:* Plain's window 48.7 and 111.5; without the line 45.9 and 112.1 (20 starts each). So the line costs 7 ms after an install and about 3 every day by our clock; Android's shows nothing of it every day.

*The engine's start, after an install, warmed up by hand (20 starts each):*

| Order | Own | Android's | Page's first paint | Key pressed 300 ms after the frame |
|---|---|---|---|---|
| All after the first frame (chosen) | 55.2 | 140.6 | 350.6 | 21.1 |
| Background part from `onCreate` | 62.7 | 146.1 | 319.6 | 20.5 |
| Everything from `onCreate`, to see the cost | 65.8 | 151.1 | 332.0 | not measured |

The page came 31 ms earlier (halves 21 and 39), and the mark asks for 50. A key takes longer than two frames of 120 Hz (16.7 ms) in both. After the frame the engine's first view holds the main thread for about 41 ms in one piece.

*Through a door (a stand-in with the flags of `RouterActivity`), after an install:* direct 56.5 and 141.9, through the door 79.1 and 164.6 (20 starts each; halves 18 and 28 ms apart). The films show the door's own window opening and Plain's sliding over it.

**The launch of A1.4 against `dev` before it (2026-12-29).** Macrobenchmark, warmed up by hand, 20 starts each in two visits, the second in the reversed order. Medians of Android's clock; the range holds the
difference in 95 of 100 draws. Rule, fixed before the numbers: not more than 1 ms slower.

| Compared with `6abc6ee0` | Cold | Difference | Warm | Difference |
|---|---|---|---|---|
| `5122bf43`: the record, the focused field, the marks | 141.9, then 144.9 | +3.0 (-2.3 to +9.1) | 45.9, then 47.2 | +1.2 (-3.5 to +6.9) |
| `866e2673`: the same, and the field never asks AutoFill (kept) | 140.4, then 137.6 | -2.8 (-6.3 to +0.8) | 45.2, then 45.7 | +0.6 (-7.6 to +3.6) |

Cold, the first build had a block of 4.2 ms in the first layout: a focused field makes Android ask AutoFill. Without it the work of the main thread until the end of the first frame is the same as before A1.4 (51.0 and 50.7 ms;
two of the 20 starts of `866e2673` were missing in the log). `onResume` is 1.1 ms longer because the AutoFill manager is now fetched there and no longer while the field is made; by Android's source, not measured alone.
Warm, the spread is Android's: in about half of the starts of either build, resuming takes 9 to 19 ms and not 4. The traces show why: `addToDisplayAsUser`, or once the call to the accessibility service, waits for the lock of the
window manager while its animation thread holds it. The process of Plain Preview lay in memory during all visits.

**The phone's bar at the launch: an open budget (P3-07, 2026-12-29).** Cold starts on the Pixel to the first display, counted by turns, the store of finished GPU programs emptied before each as after an install, 8 rounds of
5 starts each. The mark is 4 ms, and **both pairs miss it**. `dev` has no bar at all there. Counted again below, both builds from one commit.

| Pair | `dev` 01008ee4, median | With the bar, 8938ca85 | Difference | 95 % |
|---|---|---|---|---|
| Field closed, the bar in the first frame | 134.7 ms | 141.9 ms | +4.9 ms | -0.8 to +10.7 |
| Field open | 139.7 ms | 147.3 ms | +6.8 ms | -0.1 to +13.7 |

The bar's build is that commit with the lines of `BrowserActivity` that came into the tree only afterwards.

**With the store kept, which is every start but the first after an install,** the same builds recorded, 10 starts each in two visits. A recording slows a start a little, for both alike, and no interval is claimed for 10.

| Pair | `dev`, median | With the bar |
|---|---|---|
| Field closed | 134.1 ms | 128.2 ms, and 133.9 in two later visits |
| Field open | 137.0 ms | 136.0 ms |

**Where the difference after an install comes from: the thread that draws.** The same recordings with the store emptied, field closed, 15 starts a build, medians in ms. The bar's build still had the hidden frame, so its work came
earlier than in today's app and is not the same work at the same moment.

| Work until the first frame is done | `dev` | With the bar |
|---|---|---|
| First picture sent to the GPU | 4.3 | 3.6 |
| Program that fills shapes | 4.6 | 3.0 |
| Two programs that draw pictures, **new** | | 2.6 and 1.9 |
| Program that draws text, **new** | | 2.1 |
| The bar's pictures | | 0.6 |
| Together | 9.2 | 14.9 |

So the three new programs take 6.6 of it, and the sum grows by 5.7, as much as the counted 4.9. With the field open (10 starts) the sum is 11.1 and 18.2. A later start finds the finished programs and pays none of it.

**The bar alone, both builds from one commit** (f0b5a53d, 2026-12-30): once as it is and once with the bar neither made nor drawn. The page keeps its place, so nothing is laid out differently, and that part of the
bar's cost is not in the difference. Without the bar and with the field closed the window is almost empty paper: the first glyph and the first text of any screen would pay part of this too. Store emptied, 5 starts a round:

| Pair | Without the bar, median | With it | Difference | 95 % | Rounds |
|---|---|---|---|---|---|
| Field closed, the bar in the first frame | 131.1 ms | 151.9 ms | +22.8 ms | +8.8 to +36.7 | 4, worse |
| Field open | 147.0 ms | 150.5 ms | +4.2 ms | -1.6 to +10.0 | 8, not decided |

**The programs in that first frame,** the build with the bar, 5 recorded starts each, medians in ms, of all that the frame compiles. Without the bar and with the field closed it compiles none.

| Program | Field closed | Field open |
|---|---|---|
| That draws pictures | 4.0 | |
| That draws text | 2.1 | 2.1 |
| That fills shapes | 2.9 | 3.1 |
| Together, median of the sums | 10.0 | 5.3 |

**Where the rest is, field closed.** 5 recorded starts of each build, not counted by turns, medians in ms:

| Part of the start | Without the bar | With it |
|---|---|---|
| Until the app's own code begins | 46.8 | 42.9 |
| From there to the first layout and drawing | 52.7 | 61.9 |
| Of that, the window's `onCreate` | 9.6 | 13.5 |
| From the first layout to the finished frame | 8.5 | 26.6 |
| Of that, the thread that draws | 4.0 | 16.6 |
| The whole start | 111.7 | 131.0 |

Beside the 10.0 ms of programs no part stands out: 3.2 for shaping the pill's one text, about 4 in `onCreate`, about 3 for the drawing itself. There is one pass of layout, and no picture of the bar is sent to the GPU in that frame.

**Decided by the lead: the bar stays as it is.** The mark of 4 ms for a start after an install is judged by the open field, because a first start has no last tab and opens the search. It stands at +4.2 ms, not decided.

**Who meets the closed field with an empty store.** By Android's documentation and source, not tried on a device: from Android 14 on the store lies in the app's `cache` folder (`ActivityThread`, `HardwareRenderer.setupDiskCache`), and an
update of an app empties only `code_cache`. Plain needs Android 15, so an update of Plain keeps the store and costs nothing here. It is empty after an install, when the person or a phone short of space clears the cache, and when
the graphics driver has changed (`ShaderCache::validateCache`), as after some system updates. Then a start to the last tab costs the 22.8 ms once.

A recording "with the store kept" needs a start before it that stays open for a while: in the older recordings two starts of more than 6 s came first, and no later one compiled anything. Without them every start compiles again, as in two recordings of this day, which do not count.

**The hidden frame, with it and without** (`-PlainPerfNoHiddenFrame`), field closed. Store emptied, counted, 8 rounds: 146.5 ms with it, 145.3 without (mean of the rounds -2.2 ms, 95 % -15.7 to +11.4). Store kept, 10 recorded
starts each: 133.9 ms with it, 134.5 without. The rule written before the numbers would have kept it: it was to go only if the starts were not slower without it in both, and where the two disagreed the kept store was to decide.
**The lead decided against that rule:** it had no measure for a difference far inside the scatter, and these numbers show no gain. In 5 of 10 starts the hidden frame was still being drawn when the window wanted the thread that
draws. So it is gone, and the build without it is the one counted here. It is to be tried again only if a phone with a slow first frame shows the need.

**What it would cost on a slower phone.** The first column is measured on the Pixel, the others are that number times two and three. No slower phone was tried.

| Block on the main thread, after an install | Pixel | 2x | 3x |
|---|---|---|---|
| `bindApplication`, half of it opening the APK's code | 20 | 40 | 61 |
| Making `BrowserActivity`, before the cure 17 | 14 | 28 | 42 |
| Resume | 7 | 15 | 22 |
| First layout and drawing, before the cure 24 | 20 | 41 | 61 |
| Together: own work before the first frame | 61 | 124 | 186 |
| The engine's first view, after the frame | 41 | 83 | 124 |

What they are made of: in the making of the Activity the field took 7.6 ms (its line 2.3, the rest Android's text editor), the window's frame 3, the claim of the window 2.0, the paper 0.5. In the first drawing our own measuring
and recording is under 2 ms; the rest waits for the thread that draws: the line's picture 5.3 ms and its GPU program 6.0, another program 6.6. App Startup takes 0.4 ms. At three times the time the first
frame alone would miss the iPhone's target of 150 ms.

**The Baseline Profile (F5.4, 2026-12-29).** Macrobenchmark's cold and warm start on the Pixel, 8 rounds of 5 starts a side by turns, medians in ms. The range is the 95% interval of the difference. The cold start drops the phone's file cache first.

| Compared | Start | Without | With | Difference |
|---|---|---|---|---|
| Only the libraries' profiles, against Plain's own too | Cold | 153.6 | 151.2 | -2.2 (-8.9 to +4.6), cannot tell |
| The same | Warm | 50.5 | 49.2 | -2.3 (-7.9 to +3.3), the same |
| No profile at all, against Plain's own | Cold | 149.8 | 148.5 | -0.2 (-7.2 to +6.7), the same |

The sides do differ: right before the start Android says `verify` with 33 KB of compiled code for the one and `speed-profile` with 3.8 MB for the other, and `BrowserActivity.onCreate` runs interpreted in the one and compiled in the other.
The traces show why the total does not move (5 cold starts a side, medians, without and with):

| Part of a cold start | None | Plain's own |
|---|---|---|
| Opening the APK with its compiled code | 4.4 | 11.1 |
| From the start of the Activity to the end of the first frame | 62.7 | 55.9 |
| The main thread runs, in all | 46.2 | 43.0 |
| All, to the first drawing | 152.8 | 150.1 |

*The everyday start:* the process is ended before each start and the phone's file cache is kept. 8 rounds of 5 starts a side by turns.

| Compared | Measure | Without | With | Difference |
|---|---|---|---|---|
| Only the libraries' profiles, against Plain's own too | Start to the first drawing | 133.3 | 125.3 | -8.5 (-17.5 to +0.5) |
| The same | The first opening of the main database | 17.8 | 12.9 | -5.4 (-14.2 to +3.4) |
| No profile at all, against Plain's own | Start to the first drawing | 133.6 | 125.2 | -10.7 (-20.1 to -1.4), better |
| The same | The first opening of the main database | 16.6 | 12.8 | -3.3 (-11.9 to +5.4) |

By the gate's own rule only the third row is proved; the others it calls "cannot tell". All four point the same way: of 32 pairs of rounds 27 were lower with the profile. So it gains where people start Plain, and loses nothing where the cache is empty.
**Which section each number of the store covers.** The two are not the same and are never compared:

| Section, in these builds alone | Covers | Start | Without | With |
|---|---|---|---|---|
| Around `Databases.openMain` | From the first asker: the gate, SQLite's library, the file, both connections, the migration check | Everyday | 16.6 to 17.8 | 12.8 |
| `tab.sessionLoad` | Only the read of the stored tabs, once the database is open | File cache empty | 3.5 | 3.1 (-3.3 to +2.1), the same |

The target of 50 ms is for the opening, so it is met **for an empty store in the app**. **Open: a store with a person's years of history, in the app.** The harness of E2 opened one with 300,000 visits as fast as an empty one (`docs/decisions.md`, "Storage skeleton").

**What the 150 ms of a cold start are made of** (with the profile, medians of the same 5 starts, dev's first screen: a field and the button for more; no bar yet):

| From | Takes | What it is |
|---|---|---|
| The start to Plain's process | 46 | Android |
| The process to `bindApplication` | 24 | Android |
| `bindApplication` to our Application object | 20 | 11 of it opening the APK: the compiled code, its picture of ready classes, its check |
| To the start of the Activity | 4.5 | |
| To its resume | 23 | about 7.5 of it waiting, 4 for the answers of other processes |
| To the first layout | 12 | the resume |
| First layout and drawing | 21 | the main thread works 4 and waits 17 for the thread that draws |

*The thread that draws, first frame:* 4.6 for the Vulkan device (begun earlier, beside the main thread). Then in the frame itself one picture of 54x54 pixels, 4.5: there is one in each start, the glyph of the button for more by the code (the one
picture of that screen). The next upload, the paper's tile of 256x256, took 0.5 (seen in one start), so the 4.5 look like the price of the first upload and not of each picture. Then two new GPU programs, 2.4 and 3.0, in 7.1 for sending the commands.
A cold test throws the stored programs away before each start. When the paper's tile arrives, the second frame makes another program (4.7, one start).

*What fills the 3.8 MB of compiled code:* the profile names 6,625 methods, and 1,932 of them come only from the libraries' own profiles (Compose most of all). With those profiles alone it is 3.1 MB, so ours add 0.7. The names of ours are what the two drives ran.

**SP-4 and SP-3 asked again with the profile (F5.4, 2026-12-29).** *The start order,* 8 rounds of 5 cold starts a side by turns, file cache empty. The page is a line of text that the app itself opens right after its first frame, in these builds alone.

| | All after the first frame (kept) | Background part from `onCreate` | Difference |
|---|---|---|---|
| Start to the first drawing | 148.1 | 151.8 | +5.4 (-2.2 to +12.9), cannot tell |
| The page's first paint | 444.3 | 399.9 | -45.7 (-64.9 to -26.5), better |

The mark asks for 50. It is missed by less than the measurement can tell.

*Reading rows,* in the app on the phone: five columns, a table in memory, both ways by turns, all of `:core:sqlite` compiled. Middle of 1,000 reads (20 rows) and of 120 (1,000 rows), then the middle of 5 starts, in microseconds.

| Rows | By column | In batches | Saved, start by start |
|---|---|---|---|
| 20 | 124 | 110 | 9 to 13% |
| 1,000 | 584 | 446 | 24 to 25% |

The rule asks for 20% at both. Batches miss it at 20 rows.

**The splash's pictures (P3-31, 2026-12-30, `9bf4440d`).** On the Pixel at density 2.25, in an app of their own in release form, 12 cold starts each, no page and no engine beside them. App and script: `spikes/imprint` at that commit. Medians in ms.

| | Not compiled | Compiled |
|---|---|---|
| The imprint alone, plain Kotlin | 57.5 | 22.5 |
| The whole set of a first run, two threads | 103.9 (98.1 to 114.4) | 45.6 (40.9 to 50.0) |
| The whole set from the cache | 13.8 (10.3 to 18.5) | 13.6 (9.7 to 23.0) |

The process is 17 to 18.5 ms old when it begins, so a first run has about 270 ms. **Derived, not measured:** density 3 has about 1.8 times the pixels, which would make the slowest first run about 200 ms.
The set takes 5.3 MB of memory at density 2.25 (5,339,032 bytes) and about as much on the disk. The two threads beside the engine's start are not measured yet (P3-33).

**The first letters on a cold history file (P3-09, 2026-12-31, `26afe9fa`).** On the Pixel, from the shell and not in the app: 100,000 pages, 60 words each way, nothing of the file in memory before a word, the reading ahead finished before the first letter. Milliseconds.

| Read before the word | First letter, p50 | First letter, p95 | Slowest | Every letter, p50 | Every letter, p95 | Slowest |
|---|---|---|---|---|---|---|
| Nothing | 20.6 | 25.2 | 45.8 | 5.7 | 28.0 | 90.2 |
| `historyLead` | 13.4 | 14.8 | 16.4 | 4.2 | 25.8 | 87.8 |
| `historyLead`, then one search (kept) | 7.5 | **9.4** | 10.2 | 4.0 | **21.9** | 92.1 |

The same with the ways in the reverse order (`2c8681a4`, the same day, 30 °C):

| Read before the word | First letter, p50 | First letter, p95 | Slowest | Every letter, p50 | Every letter, p95 | Slowest |
|---|---|---|---|---|---|---|
| Nothing | 19.1 | 23.5 | 25.7 | 5.7 | 26.0 | 92.7 |
| `historyLead` | 13.5 | 15.3 | 16.8 | 4.4 | 26.3 | 93.5 |
| `historyLead`, then one search (kept) | 8.0 | **9.4** | 12.4 | 4.1 | **22.7** | 78.6 |

The goal is 16 at p95: the first letter meets it in both orders, all letters together do not.

**The start on a day with the default-browser row: an open point, to be settled before the release** (P3-34, 2027-01-01, `314cea1b9` against `a748932ff`, benchmark builds on an emulator of a Mac, so for the comparison alone). To the first frame the start with the row took 89.2, 91.0 and 90.0 ms, and without it 79.6, 76.7 and 85.9: about 9 ms later. Three rounds of 5 starts, so this is not proved; three other runs had starts without the app's trace and do not count. To the first display 16 rounds cannot tell (+0.6 ms, interval -72 to +73). **Suspected, not proved:** the Baseline Profile has nothing of the rows under the field, so the first row is made by code that is not compiled. With rules for these rows written into both builds' profiles, the start with the row was no longer the later one: 82.0, 78.2 and 88.9 ms against 88.6, 88.2 and 94.1, again three rounds and no proof. The release's recording of the profile makes the row (`baselineprofile/drives.tsv`), and the pair is measured again with it. On most days there is no row.

**The script that hides adverts by their names** (02 7.8 part 4, a trial in the engine's test app, 2026-12-31, the same phone, WebView 159). A frame asks the app for its rules, and then for the names that it has. First paint against the
same page without the script, median of the pairs of loads:

| Page | First paint | Later by | p95 later by | Load later by |
|---|---|---|---|---|
| One frame, 45 pairs | 92 ms | 8 ms | 0 ms | 9.0 ms |
| The same page again, no script | 84 ms | 0 ms | -4 ms | -1.0 ms |
| Ten frames, 43 pairs | 160 ms | 32 ms | 32 ms | 37.8 ms |
| The same page again, no script | 136 ms | 4 ms | 0 ms | 5.7 ms |

In that trial all ten frames ask. A frame that the blocker stops asks nothing.

The script as it is built (2027-01-02, `178c083cc`, the same phone, WebView 159.0.8154.107), against the same page without it. Medians of the pairs of loads in ms, with the middle half of the pairs; a minus is earlier.

| Page | Pairs | First paint | Later by | p95 later by | Load | Later by | p95 later by |
|---|---|---|---|---|---|---|---|
| One frame | 22 | 84.0 | -4.0 (-16.0 to 8.0) | 4.0 | 78.2 | -3.8 (-7.8 to 5.2) | -2.1 |
| The same again, no script | 22 | 88.0 | -4.0 (-16.0 to 4.0) | -4.0 | 78.1 | -5.8 (-16.4 to 3.5) | -7.5 |
| Ten frames | 19 | 160.0 | 0.0 (-28.0 to 28.0) | 20.0 | 199.5 | 18.6 (-3.4 to 31.4) | 31.7 |
| The same again, no script | 19 | 148.0 | -16.0 (-36.0 to 36.0) | -8.0 | 193.7 | 2.0 (-34.2 to 13.6) | -7.2 |
| Ten frames, 5 stopped | 18 | 172.0 | -20.0 (-36.0 to 40.0) | -16.0 | 217.2 | 5.3 (-5.3 to 12.0) | -9.8 |
| The same again, no script | 18 | 192.0 | 8.0 (-16.0 to 36.0) | 64.0 | 215.0 | -1.1 (-14.9 to 11.5) | 61.1 |
| Ten frames, 8 stopped | 18 | 212.0 | -8.0 (-20.0 to 16.0) | -12.0 | 246.3 | 1.7 (-3.0 to 8.7) | 0.1 |
| The same again, no script | 18 | 204.0 | -4.0 (-24.0 to 16.0) | -16.0 | 243.3 | -4.3 (-9.8 to 10.8) | 4.0 |

First loads of a page whose site is allowed, reached from another site, in the same visit: blocked in 0 of 60 that name no page and in 0 of 60 that name theirs.

| Date | SHA | Target | Launch ms | Field ms | Hitch ms/s | Gallery ms | Swipe ms | Last tab ms | Focus ms | Suggest ms | Link paint ms | Gallery tab ms | Close ms | Card close ms | New tab ms | Memory MB | Heavy hitch ms/s | Sheet drag hitch ms/s | Collapse hitch ms/s | Chat hitch ms/s | Close hitch ms/s | Card close hitch ms/s | Launch display ms | Warm display ms | OS | Result |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| 2026-12-29 06:30 | 6abc6ee0a122 | device | not built | not built | not built | not built | not built | not built | not built | not built | not built | not built | not built | not built | not built | not built | not built | not built | not built | not built | not built | not built | 137.6 | 42.3 | Android 17 (google/komodo/komodo:17/CP4A.261205.008.B2/16937301:user/release-keys) | pass, 2 of 22 |
| 2026-12-29 09:20 | 5122bf43401d | device | not built | not built | not built | not built | not built | not built | not built | not built | not built | not built | not built | not built | not built | not built | not built | not built | not built | not built | not built | not built | 142.8 | 48.0 | Android 17 (google/komodo/komodo:17/CP4A.261205.008.B2/16937301:user/release-keys) | pass, 2 of 22 |
