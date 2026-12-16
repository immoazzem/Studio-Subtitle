# Classic Japanese content-aware timing stage (private QA)

Port of the **live** `TimingAdjuster.adjust_timings_content_aware` called after the content/CPS cleaning pass and before defensive empty cleanup/renumber/write in pinned WhisperJAV v1.10.4 (18d29a5). Not old overlap helpers; the actual method deliberately does not sort, clip or deduplicate overlaps. Nothing from here is wired into Studio or changes a preset.

The original list is mapped by raw SRT index, with the last duplicate original winning. Each remaining modified line is tested in its existing order. A line without a matching original is untouched. For a match, first applicable reason wins:
1. **A** raw trimmed Unicode text length differs by more than 30%.
2. **C** duration changed by more than 250 ms and current raw trimmed length <20.
3. **B** modified duration exceeds 12 s (not 7 s; 7 s is the replacement duration ceiling).
4. **D** tag-stripped/trimmed text has at least one character and positive duration shorter than 1 character/sec. This method counts interior newlines, unlike the previous CPS purge.

For adjusted entries, preserve text and fixed end, set start to max(0,end−trunc(clamp(raw trimmed code points / 7, .5s, 7s) × 1000)). Start can move earlier or later; the old positioning metadata is omitted in reconstructed adjusted items, but retained in untouched ones. Emit the adjustment reason and original incoming index/ordinals before renumbering everything in original modified list order. No gap or overlap repair is part of this step.

The oracle executes original pinned [TimingAdjuster](https://github.com/meizhong986/WhisperJAV/blob/18d29a5c5a0bd01391ac41a3aaa1e48c47f9798c/whisperjav/modules/timing_adjuster.py) and [constants](https://github.com/meizhong986/WhisperJAV/blob/18d29a5c5a0bd01391ac41a3aaa1e48c47f9798c/whisperjav/config/sanitization_constants.py) directly in Python, using actual pysrt 1.1.2 objects plus raw Japanese SRT parsed via pysrt. It runs the pinned wrapper's constructor with a configuration recorder to derive its actual Japanese min/max duration settings; no claim that the full wrapper was run. Three source blobs Git-hash-checked before running. JVM proof: **511 batches / 2382 exact output rows**, plus exact original-index audit and movement for 1552 A, 257 C, 81 B, 71 D. Cases include duplicate indices, orphans, overlap order, position metadata, equality boundaries, short ends, UTF-16 surrogate pairs and Python unicode whitespace. No text output retained.

```sh
kotlinc Timing.kt -include-runtime -d timing.jar
python3 oracle.py /pinned/timing_adjuster.py /pinned/sanitization_constants.py /pinned/srt_postprocessing.py java -cp timing.jar com.studiosubtitle.TimingKt
```

Prior CPS stage is separate. Dynamic hallucination/repetition and final Japanese file filter, whole-process recursion/error behavior, final output parity, and product integration remain independent and unimplemented here.
