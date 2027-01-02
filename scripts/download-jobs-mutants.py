#!/usr/bin/env python3
"""Breaks the rules of the job that keeps Plain at work while files come (DownloadBatches) one by one and checks that the tests notice each (docs/testing.md).

    scripts/download-jobs-mutants.py [<words of a break's name> ...]    a build job
"""
import pathlib
import sys

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent / "lib"))
import mutants

JOBS = "DownloadBatches.kt"

BREAKS = [
    ("jobs: one that waits stays", JOBS, "Job.Waits -> phone.unschedule()", "Job.Waits -> Unit"),
    ("jobs: one that works stays", JOBS, "Job.Works, Job.Shows -> phone.finish()", "Job.Works, Job.Shows -> Unit"),
    ("jobs: a refusal is a job", JOBS, "if (phone.schedule(batch)) Job.Waits else Job.None", "run { val _ = phone.schedule(batch); Job.Waits }"),
    ("jobs: a window brings no other try", JOBS, "if (notice != null && job == Job.None) schedule()", "Unit"),
    ("jobs: each window brings another job", JOBS, "if (notice != null && job == Job.None) schedule()", "if (notice != null) schedule()"),
    ("jobs: a window brings back what the person ended", JOBS, "notice != null && job == Job.None", "notice != null && (job == Job.None || job == Job.Ended)"),
    ("jobs: the person ends nothing", JOBS, "        if (byPerson) ended()\n", ""),
    ("jobs: it comes again after the person's end", JOBS, "return !byPerson", "return true"),
    ("jobs: the files after the person's end have none", JOBS, "before == null || job == Job.Ended && hasMore", "before == null"),
    ("jobs: what the person ended begins again", JOBS, "job == Job.Ended && hasMore", "job == Job.Ended"),
    ("jobs: a window brings one for nothing", JOBS, "if (notice != null && job == Job.None) schedule()", "if (job == Job.None) schedule()"),
    ("jobs: one of before begins", JOBS, "notice != null && batch == this.batch", "notice != null"),
    ("jobs: one begins for nothing", JOBS, "notice != null && batch == this.batch", "batch == this.batch"),
    ("jobs: batches have one number", JOBS, "            batch++\n", ""),
    ("jobs: one that was taken back is none", JOBS, "Job.Ended else Job.Waits", "Job.Ended else Job.None"),
    ("jobs: it shows itself at once", JOBS, "if (it) job = Job.Works }", "if (it) { job = Job.Shows; phone.post(notice!!, button) } }"),
    ("jobs: one that is gone comes back by itself", JOBS, "if (isNow(batch)) job = Job.None }", "if (isNow(batch)) job = Job.Waits }"),
    ("jobs: progress is not shown", JOBS, "        if (job == Job.Shows) phone.post(next, button)\n", ""),
    ("jobs: progress shows it before its time", JOBS, "if (job == Job.Shows) phone.post", "if (job == Job.Works || job == Job.Shows) phone.post"),
    ("jobs: a button takes what comes later", JOBS, "if (isNew || buttons.getValue(button) != next.files) buttons[++button] = next.files", "buttons[if (isNew) ++button else button] = next.files"),
    ("jobs: a button keeps what is hidden", JOBS, "if (isNew || buttons.getValue(button) != next.files)", "if (hasMore)"),
    ("jobs: a button lacks the new file", JOBS, "if (isNew || buttons.getValue(button) != next.files)", "if (isNew)"),
    ("jobs: each byte has a button", JOBS, "if (isNew || buttons.getValue(button) != next.files)", "if (true)"),
]

if __name__ == "__main__":
    sys.exit(mutants.main("download-jobs-mutants", BREAKS, {JOBS: ["DownloadBatchesTests"]}, "platform/android", "testDebugUnitTest", "platform/android/src/main/kotlin/com/plainbrowser/platform/android/"))
