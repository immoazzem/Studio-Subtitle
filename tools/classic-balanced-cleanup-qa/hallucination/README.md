# Balanced hallucination remover — strict Japanese host trial only
Pinned WhisperJAV 18d29a5c5a0bd01391ac41a3aaa1e48c47f9798c. Balanced calls the standard SRT postprocessor on its stitched SRT; Japanese postprocessing defaults remove_hallucinations to true, and the sanitizer calls the public remover before repetition. This trial compares against the original pinned Python class with a strict gate and the original bundled exact/regex files, both verified by SHA-256. It exercises the production strict rule order: fully bracketed context, emojis, exact full line, trailing punctuation stripped, fully normalized exact, then ordered regex including slice replacements. No fuzzy branch or relaxed passthrough is invoked in the strict Japanese public method.

The actual Python loader uses fresh cache (<7 days), then mutable remote gist, then stale cache, then bundled fallback. This test intentionally supplies pinned bundled data directly; it does not model downloads, stale caches, gate configuration, other languages, counters, or full pipeline integration. The resource data is read in memory at test time, not copied here. Neither Android release source nor CI references this trial. Its Kotlin rule set assumes the pinned regex syntax, not arbitrary custom database configuration.

Run with Kotlin 2.0.21 (compiler setup from integrated-host/work/jars):
```bash
JARS=../integrated-host/work/jars
java -cp "$JARS/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -classpath "$JARS/kotlin-stdlib-2.0.21.jar" -d /tmp/studio-klass-hall.jar ClassicHallucination.kt Main.kt
python compare.py /path/to/pinned/upstream-whisperjav "/tmp/studio-klass-hall.jar:$JARS/kotlin-stdlib-2.0.21.jar"
```
