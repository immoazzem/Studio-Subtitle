# Classic Balanced default-strict Japanese final file gate oracle

Verified Kotlin with 4,534 deterministic neutral strings against the original pinned WhisperJAV v1.10.4 Python path. Actual pysrt 1.1.2 file filtering and renumbering verified separately. Keep 3,879; empty drops 202; sound-only drops 453. This is a one-stage test, not a full sanitizer or product path. It does not implement the optional relaxed override.

Checkout exact upstream `18d29a5c5a0bd01391ac41a3aaa1e48c47f9798c`, then use Kotlin 2.0.21, Python 3 with pysrt 1.1.2, and the following commands in a scratch copy of this directory:

```bash
mods=/path/to/WhisperJAV/whisperjav/modules
f="$mods/subtitle_pipeline/cleaners/nonlinguistic_utterance_filter.py"
g="$mods/subs_sanitization_gate.py"
python oracle.py "$f" "$g" .
kotlinc Gate.kt Tables.kt Main.kt -include-runtime -d gate.jar
python oracle.py "$f" "$g" . java -jar gate.jar
```

Tables are generated only in scratch directly from the pinned language, sound-kana and punctuation constants. No optional remote language list is read. The wrapper applies this file gate after content cleanup and retiming; text-only English lines do not save an otherwise sound-only Japanese entry, but one real Japanese dialogue line does. This stage models classifying a parsed subtitle, not byte-preserving parse/format.
