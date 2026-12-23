# Pinned tokenizer / C++ word timing parity checkpoint — 2026-12-23

Isolated QA only (source checkpoint bc42689109c6241d54f1e7e151dc65602d9d9662). No app/JNI integration, ARM rebuild, device run or APK.

The previous mapper now has a bounded stdin CLI and fail-closed Python comparison adapter. The existing real CT2 large-v2 smoke supports an optional `--word-mapper` that uses the *same* alignment path, probabilities and exact word-token lengths returned by the pinned Faster-Whisper oracle. No second inference is needed. The adapter compares counts, token order/ranges, times and confidences; a failed comparison prevents the smoke success message. Options-only cannot claim real word parity.

Verified on Linux x86_64 with CTranslate2 4.8.3, tokenizer 0.21.4, NumPy 2.5.5:
- Stub CLI red (6 cases, 2 failures/2 errors because no mapped groups); real CLI green 6/6, including timing and confidence corruption, missing row, reordered tokens, trailing input.
- Existing 19 C++ mapper cases still pass.
- Exact pinned tokenizer sidecars and upstream AST hashes verified. Four neutral synthetic text examples (Japanese punctuation and mixed Japanese/English), **46 text tokens, 39 word groups**, all exact group ranges and time/confidence comparisons passed using actual tokenizer and upstream `find_alignment`, but deliberately synthetic monotonic DTW pairs and probabilities. This is not a CT2 inference test.
- Options-only still passes existing suppression contract. Options-only plus mapper rejected (exit 2).
- GitHub-stored source matched tested local files byte for byte, followed by rerun of six controls and pinned-tokenizer comparison. UCX prints an environment VFS socket warning but all test commands returned their expected status.

Commands (run in this directory, with verified pinned source/sidecars):
```sh
g++ -std=c++17 -Wall -Wextra -Werror -O2 word_mapper_cli.cpp -o word_mapper_cli
python -m unittest -v test_word_mapper_parity.py
python test_pinned_tokenizer_word_parity.py /path/to/bundle /path/to/upstream ./word_mapper_cli
python run_large_v2.py /path/to/bundle /path/to/upstream /path/to/neutral-ja.f32 --compute-type int8_float32 --word-mapper ./word_mapper_cli
```

Last command remains pending: current workspace no longer has the 3.09 GB verified weight. Fresh download was canceled at ~31.7 MB because throughput was under 1 MB/s (~1 hour estimated) and cannot finish in this pass; partial is not accepted as model.bin. Previous paired host inference is still valid evidence for its own scope, not this new mapping. Next: complete new real CT2 comparison when pinned asset available, then dynamic frame limits, real Android integration/export and signing. Full Gradle/Android suite not rerun because only QA CLI/host tools changed.
