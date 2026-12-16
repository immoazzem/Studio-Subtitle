# Whisper Small timestamp preview

The Android reconstruction is based on WhisperJAV v1.10.4 (commit
18d29a5c5a0bd01391ac41a3aaa1e48c47f9798c), licensed under the MIT License:
https://github.com/meizhong986/WhisperJAV/blob/18d29a5c5a0bd01391ac41a3aaa1e48c47f9798c/LICENSE

The separately downloaded Whisper Small model is OpenAI Whisper, converted by
whisper.cpp and pinned at ggerganov/whisper.cpp revision
5359861c739e955e79d9a303bcbc70fb988958b1. Model weights and whisper.cpp are MIT:
https://github.com/openai/whisper/blob/main/LICENSE
https://github.com/ggml-org/whisper.cpp/blob/master/LICENSE

This implementation uses the existing pinned CrispASR runtime. The optional
timing model's decoded text is not displayed or saved.

The optional combined preview adapts the same pinned WhisperJAV project's
`whisperjav/crispasr/aligner.py` and `whisperjav/modules/subtitle_pipeline/timing_rules.py`:
original-text attachment and timestamp-guided Japanese break selection.
Studio validates the alignment and keeps the original raw export separately.

## WhisperJAV license

MIT License

Copyright (c) 2023 meizhong986

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
