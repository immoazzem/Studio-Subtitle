"""Widen the chosen binder boundary only in this disposable debug instrumentation build."""
import os
from pathlib import Path
if (os.getenv('GITHUB_ACTIONS'),os.getenv('GITHUB_REF')) != ('true','refs/heads/qa/model-repair-process-recovery'):
    raise SystemExit('Isolated model-repair-process-recovery QA only')
p=Path('app/src/main/java/com/studiosubtitle/StudioModelTransfer.kt')
s=p.read_text()
line='            val id = downloads.enqueue(request)\n'
assert s.count(line)==1, 'OS enqueue boundary not unique'
p.write_text(s.replace(line,'            repairDeathQaWitness(context,"before")\n'+line+'            repairDeathQaWitness(context,"after")\n'))
p.with_name('RepairDeathQaWitness.kt').write_text('''package com.studiosubtitle
import android.content.Context
import android.os.SystemClock
import java.io.File
internal fun repairDeathQaWitness(context:Context, point:String) {
    val requested=File(context.cacheDir,"repair-qa-boundary")
    if(!requested.isFile || requested.readText()!=point) return
    File(context.cacheDir,"repair-qa-witness").writeText(point)
    val until=SystemClock.elapsedRealtime()+100_000
    while(SystemClock.elapsedRealtime()<until) SystemClock.sleep(50)
    error("QA host did not force-stop Studio")
}
''')
