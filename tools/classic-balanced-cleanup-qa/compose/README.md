# Strict Japanese cleanup composition oracle

This test joins exact duplicate, symbol, CPS, retiming, and final Japanese gates without changing any app route. The two text transformers are isolated as explicit identity callbacks in this lane, so it is not the complete sanitizer. Original pinned Python `SRTPostProcessor.process` parsed and wrote the neutral scratch files. Verified 4,023 symbol inputs, 600 duplicate batches, and 45 complete files for the isolated composition.

Use the same pinned WhisperJAV checkout and Kotlin as the companion file-gate and CPS/timing QA. Add pinned `pysrt==1.1.2`, `srt==3.5.3`, `requests==2.32.5`, and Python `regex` to the temporary Python environment. Block all requests from the oracle; don't read external live dictionaries. Its strict mode must be active.

Generate `Tables.kt` as described in file-gate. Compile its Gate/Tables files and the Stage CPS/Timing files along with Composer/ComposerProbe in one module; rename the standalone CPS/Timing `main` functions in scratch if using a jar launcher. Execute `compose_oracle.py java -cp '<compiled CP>' com.studiosubtitle.ComposerProbeKt` with the pinned checkout on Python path.
