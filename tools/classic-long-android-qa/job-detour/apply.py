#!/usr/bin/env python3
"""Materialize private app-QA-only source; fail on a different StudioJobs blob."""
from pathlib import Path
import hashlib
import argparse

parser = argparse.ArgumentParser()
parser.add_argument("--checkout", required=True, type=Path)
args = parser.parse_args()
path = args.checkout / "app/src/main/java/com/studiosubtitle/StudioJobs.kt"
data = path.read_bytes()
blob = hashlib.sha1(f"blob {len(data)}".encode() + bytes(1) + data).hexdigest()
if blob != "37b5ee20e1c89283c275733db082118b1eee5519":
    raise SystemExit(f"Refusing detour on unexpected StudioJobs blob {blob}")
source = data.decode()
snippet = Path(__file__).with_name("StudioClassicLongJob.kt.inc").read_text()
def replace_once(before, after):
    global source
    if source.count(before) != 1:
        raise SystemExit(f"Expected exactly one source anchor: {before!r}")
    source = source.replace(before, after, 1)
replace_once("    internal fun startClassicPreview() {", snippet + "    internal fun startClassicPreview() {")
replace_once("    private val revisions =", "    private val classicLongTrialGate = java.util.concurrent.atomic.AtomicReference<java.util.concurrent.atomic.AtomicInteger?>()\n    private val revisions =")
replace_once("    fun cancel() { pauseGate.stop { work?.cancel() } }", """    fun cancel() {
        // Cancellation wins only before the commit CAS. Do not report a late stop as a rollback.
        val trial = classicLongTrialGate.get()
        if (trial != null && !trial.compareAndSet(0, 1) && trial.get() == 2) return
        pauseGate.stop { work?.cancel() }
    }""")
replace_once("""        val rev = (revisions[id] ?: 0L) + 1L
        revisions[id] = rev""", """        val rev = synchronized(store) {
            ((revisions[id] ?: 0L) + 1L).also { revisions[id] = it }
        }""")
path.write_text(source)
