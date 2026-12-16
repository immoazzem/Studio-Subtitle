# Classic Japanese StandardPostProcessor: exact CPS slice

This is an unshipped test-only Kotlin port of the whole **CPS survivor decision**, not full desktop cleanup. It does not alter captions, raw text, timing, current Tiny output, any app or preset. It must not be run on raw production cues in place of the preceding cleanup.

[Classic Balanced](https://github.com/meizhong986/WhisperJAV/blob/18d29a5c5a0bd01391ac41a3aaa1e48c47f9798c/whisperjav/pipelines/balanced_pipeline.py) uses `SRTPostProcessor` aliased as StandardPostProcessor on the stitched SRT, not `JapanesePostProcessor` or the Chronos overlap resolver. The [wrapper](https://github.com/meizhong986/WhisperJAV/blob/18d29a5c5a0bd01391ac41a3aaa1e48c47f9798c/whisperjav/modules/srt_postprocessing.py) selects the Japanese/CJK sanitizer. Wrapper defaults are hallucination/repetition on, repetition threshold 2, min/max subtitle duration .5s/7s absent feature overrides; the CPS constants are independent.

The pinned actual [SubtitleSanitizer process](https://github.com/meizhong986/WhisperJAV/blob/18d29a5c5a0bd01391ac41a3aaa1e48c47f9798c/whisperjav/modules/subtitle_sanitizer.py) parses raw SRT, deep copies it, then sequential dedup → hallucination removal → repetition → empty or symbol-only removal → abnormal CPS → content-aware retiming against pristine originals → defensive empty removal → renumber and save. The CJK wrapper then applies Japanese-only NonlinguisticUtteranceFilter to the sanitized file. This is not the older unused _process_with_validation method. The exact CPS rules: strip pysrt's HTML-like tags, remove LF, trim Python Unicode whitespace, count Unicode code points; for positive durations only, discard >30 CPS, or <1.0 CPS when text has 1–4 code points. Equal values survive. Zero/negative durations and empty text are decisions for a different stage; this stage alone does not remove them.

Exact Android da86ad5b: Classic preview routes retain valid measured cues as-is; non-Chronos `NativeAsr.cleanupCues` removes blank/symbol-only lines and handles overlaps/merges, and `StudioSemanticCueOverlap` is a Chronos path. None is equivalent to the desktop CPS sequence. The previous dedup proof is not bundled here. Dynamic hallucination lists, text repetition, content-aware timing, final CJK nonlinguistic handling, and complete final SRT require separate pinned behavior proofs. No integration/app default changed.

## Test
Compile Kotlin 2.0.21 and run Python with pysrt 1.1.2. Input reference source files are the pinned `subtitle_sanitizer.py`, `sanitization_constants.py` and `srt_postprocessing.py`. The probe Git-hash verifies all three, pins/audits order of the actual source methods, and executes the original CPS method on actual neutral parsed raw SRT plus generated cue cases. It proves raw parser compatibility for this stage only: it does not execute the full wrapper, online pattern fetching, or substitute stage stubs to claim full final-SRT parity.

```sh
kotlinc ClassicCpsStage.kt -include-runtime -d cps.jar
python3 oracle.py /pinned/subtitle_sanitizer.py /pinned/sanitization_constants.py /pinned/srt_postprocessing.py java -cp cps.jar com.studiosubtitle.ClassicCpsStageKt
```

Observed JVM result: **2747 exact decisions** (2112 kept, 112 fast, 523 slow-short), including actual raw parsed Japanese timing, HTML-like tags across lines, UTF-16 surrogate pairs counted as Unicode code points, rare Python whitespace, strict threshold boundaries and nonpositive durations. No output text or fixture files persisted.
