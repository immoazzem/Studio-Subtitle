# Semantic scene detection preview

The Android implementation is based on the publicly described mathematics
and pinned reference behavior of the Semantic scene detector integrated by
[WhisperJAV](https://github.com/meizhong986/WhisperJAV) at revision
`18d29a5c5a0bd01391ac41a3aaa1e48c47f9798c` (MIT). Preserve the WhisperJAV
license and notices included beside this file. The tests compare Android
adaptations against the upstream Python reference; the app does not bundle
Python, librosa, SciPy or scikit-learn.

References: [initial Semantic integration](https://github.com/meizhong986/WhisperJAV/commit/f1ab21f0ae613bdd7c2791f51bb0e30d99053f65),
[pinned scene adapter](https://github.com/meizhong986/WhisperJAV/blob/18d29a5c5a0bd01391ac41a3aaa1e48c47f9798c/whisperjav/modules/scene_detection_backends/semantic_adapter.py),
and [ChronosJAV overlap resolver](https://github.com/meizhong986/WhisperJAV/blob/18d29a5c5a0bd01391ac41a3aaa1e48c47f9798c/whisperjav/modules/subtitle_pipeline/cleaners/scene_overlap_resolver.py).
The upstream vendored engine's original ancestor URL is not verified; this
notice does not claim a separate license from that ancestor.
