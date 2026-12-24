# Stable-ts second-pass Silero candidate (debug QA only)

This candidate is separate from the 1.25 MB initial Faster decoder-input VAD.
Official source: https://github.com/snakers4/silero-vad/tree/446da2ad95fc90d67a3b12e12ea3f5410b9b3ec4
Asset: `src/silero_vad/data/silero_vad.onnx`, revision `446da2ad95fc90d67a3b12e12ea3f5410b9b3ec4`,
2,204,103 bytes, SHA-256 `f6f4407b41e05e277e7f5cfd9b9ae957b1dfe763c6076a934734c0b448e09b31`.

The file is not bundled. The debug-only, explicitly confirmed Faster QA action
may obtain these exact bytes only if the verified candidate is absent. No
dynamic Torch Hub repository selection is used. Prior host native ONNX
comparison matched the pinned candidate and JIT masks on specific fixtures;
this is not a claim about every future upstream Torch Hub revision or handset.

MIT License

Copyright (c) 2020-present Silero Team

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
