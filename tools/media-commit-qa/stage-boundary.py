"""Insert a blocking witness only in the disposable instrumentation build."""
from pathlib import Path
import os
if (os.getenv("GITHUB_ACTIONS"), os.getenv("GITHUB_REF")) != ("true", "refs/heads/qa/atomic-media-result"):
    raise SystemExit("Isolated atomic-media-result CI only")
src = Path("app/src/main/java/com/studiosubtitle/StudioJobs.kt")
code = src.read_text()
# The pause never consults or changes a cue, the old files, the commit marker or the receipt.
for point, line in [
    ("before", "            atomicWrite(next.edited, cueJson(edited), verify = true)"),
    ("after", "            store.saveMediaResult(p.id, cues, rawFirst, check)"),
]:
    line += "\n"
    assert code.count(line) == 1, (point, "ambiguous or missing boundary")
    indent = line[:len(line)-len(line.lstrip())]
    code = code.replace(line, line + indent + f'mediaCommitQaWitness(ctx, "{point}")\n', 1)
src.write_text(code)
src.with_name("MediaCommitQaWitness.kt").write_text('''
package com.studiosubtitle
import android.content.Context
import android.os.SystemClock
import java.io.File
internal fun mediaCommitQaWitness(ctx: Context, point: String) {
    val request=File(ctx.cacheDir,"commit-qa-request")
    if(!request.isFile || request.readText()!=point) return
    File(ctx.cacheDir,"commit-qa-witness").writeText(point)
    val end=SystemClock.elapsedRealtime()+110_000
    while(SystemClock.elapsedRealtime()<end) SystemClock.sleep(50)
    error("Host did not stop the worker")
}
''')
