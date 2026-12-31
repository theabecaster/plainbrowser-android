# Device matrix

The screens every UI change is checked on. The rows, with sizes, settings and the source of each number:
`scripts/lib/matrix-rows.tsv`. "Plan 01, 2.12" points to a working paper that is not published (`architecture.md`, "The plan").

## Design order

1. Book foldables, folded and unfolded. Every feature is designed here first.
2. Flip phones, with the tabletop posture.
3. Tablets.
4. Slab phones: it must work on every one.

Look at the tall folded cover first. Layout comes from window size classes, bounds and fold state (plan 01, 2.16), never from device model or orientation.

## When

- Every UI change runs `matrix.sh --quick` for the screens and states it touches, before it is handed back.
- A change that adds or changes words runs its quick rows in English and Spanish (`--lang es`).
- The full matrix runs once per release, on the release branch.
- The lead reads the contact sheets. A screen that is wrong on any row is a failure.

## Running it

```sh
scripts/matrix.sh --quick --out build/matrix            # every kind of screen
scripts/matrix.sh --rows oneplus,phone-ar --lang es     # these rows; a row with a language of its own keeps it
scripts/matrix.sh --sheets-only --out build/matrix      # the sheets of an earlier run again
```

It builds the app and `:uitests` in one job on the test Mac, starts one emulator after another, and makes the sheets on the Mac that asked (Python with Pillow).
`<out>/sheets/<screen>.png` has that screen on every row, one pixel for a dp, so a wide window looks wide. `<out>/summary.txt` has a line for each row. A row without a picture says why,
and the run ends with 1.

- **A new screen** gets its picture in `uitests/.../CaptureTests.kt`. A row passes only when its pictures were taken on the row's own size, density, text size, theme, contrast,
  motion, navigation bar and language, read from the row's side, as an app sees them, with a still clock and Plain alone filling the screen, and none of one bare colour (but `bar`, which is the bar over an empty window). When a
  row fails, `<out>/<row>/failed/` has the screen as the fault left it.
- **A new row** is a line of the table and a row of plan 01, 2.12. `tools/tests/test_matrix.py` compares the two.
- **What size alone does not show:** a hinge, a posture and the change between two screens. `fold-inner-book` and `fold-inner-tabletop` stand on the fold emulator, with its hinge
  at 90 degrees. It needs 29 GB free while it is made: `scripts/avd-set.sh --make fold 37.2`, and `--remove plain-fold-37.2` where the disk is short. The flip's tabletop row waits, and
  nothing shows the change between two screens yet.
- **What the sheet draws itself,** because no picture has it: the rounded corners, and a red line where the fold lies. The handle at the top of the fold rows, and the tip that may
  hang from it, are Android's.
- **A number that is no maker's** stands over the picture. The OnePlus rows are compared with a real one as soon as there is one.
- `phone-api35` has no page: its WebView is below Plain's floor (`development.md`, "Emulators").

## Quick rows

`small`, `phone`, `phone-api35`, `large`, `oneplus`, `oneplus-large`, `fold-outer`, `fold-inner`, `tablet`, `tablet-small-portrait`.

The full matrix adds flip, half-opened postures, landscape, large text, dark, reduced motion, contrast, Spanish, a layout read from the right, and split-screen rows (plan 01, 2.12).

## Device pass

Devices come last. The one real device is a Pixel: our own test apps only, no settings changed, nothing
deleted, and only the lead runs anything on it. The pass runs once per release, on the release branch: plan 01, 2.15. Its list and scripts come with step D1.
