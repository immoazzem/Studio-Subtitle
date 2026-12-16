from pathlib import Path
base = Path("app/src/main/java/com/studiosubtitle")
def replace(file, needle, addition):
    p = base / file
    old = p.read_text()
    assert old.count(needle) == 1, f"Unexpected code in {file}"
    p.write_text(old.replace(needle, addition, 1))
needle = '        setContent { StudioApp((application as StudioApplication).studio) }'
replace("MainActivity.kt", needle, needle + '''
        if ((applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0 &&
            intent.getBooleanExtra("qa_job_controls", false)) {
            (application as StudioApplication).studio.beginJobControlFixture()
        }''')
needle = '    fun togglePause() = pauseGate.toggle()'
replace("StudioJobs.kt", needle, '''
    // Disposable QA only: use the production job and callbacks with synthetic work.
    internal fun beginJobControlFixture() {
        check((ctx.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0)
        runWork("Checkpoint QA running", background = true, pausable = true) { checkpoint ->
            val count = File(ctx.filesDir, "qa-job-count")
            val cancelled = File(ctx.filesDir, "qa-job-cancelled")
            val completed = File(ctx.filesDir, "qa-job-completed")
            cancelled.delete()
            completed.delete()
            try {
                repeat(1_000) { i ->
                    checkpoint()
                    count.writeText((i + 1).toString())
                    kotlinx.coroutines.delay(100)
                }
                completed.writeText("Unexpected fixture completion")
            } catch (e: CancellationException) {
                cancelled.writeText("Cancelled")
                throw e
            }
        }
    }

''' + needle)
