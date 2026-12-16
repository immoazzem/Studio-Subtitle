# Pinned desktop Balanced native-VAD presets and version audit

This is private test tooling, not an Android preset. It leaves the shipped Tiny long preview unchanged. On pinned WhisperJAV `18d29a5c5a0bd01391ac41a3aaa1e48c47f9798c`, default Balanced resolves the native `faster-whisper` backend and overlays the dedicated `faster_whisper_vad` component before explicit flags. The runtime adapter constant is **Silero 4.0**; the older inline main.py comment mentioning 3.1 is not executable configuration.

| Sensitivity | Enter probability | Min speech (ms) | Max speech (s) | Min silence (ms) | Padding (ms) |
|---|---:|---:|---:|---:|---:|
| Conservative | .50 | 150 | 7 | 300 | 500 |
| Balanced | .40 | 100 | 6 | 300 | 400 |
| Aggressive | .30 | 80 | 6 | 300 | 300 |

The component omits an explicit exit floor by default. Pinned Faster-Whisper `ed9a06c` therefore uses max(enter−.15,.01), 98 ms minimum eligible quiet at max length, and longest eligible silence; frame grid is 512 samples / 32 ms. Do not reinterpret the maximum as a hard max emitted padded cue length or confuse regions with subtitle lines. It is the upstream splitting threshold with frame and pad accounting.

Sources: [Shared resolver](https://github.com/meizhong986/WhisperJAV/blob/18d29a5c5a0bd01391ac41a3aaa1e48c47f9798c/whisperjav/config/legacy.py), [VAD component](https://github.com/meizhong986/WhisperJAV/blob/18d29a5c5a0bd01391ac41a3aaa1e48c47f9798c/whisperjav/config/components/vad/faster_whisper_vad.py), [pinned desktop adapter](https://github.com/meizhong986/WhisperJAV/blob/18d29a5c5a0bd01391ac41a3aaa1e48c47f9798c/whisperjav/modules/silero_vad_adapter.py), [Faster-Whisper spans](https://github.com/SYSTRAN/faster-whisper/blob/ed9a06cd89a93e47838f564998a6c09b655d7f43/faster_whisper/vad.py).

Desktop 4.0 uses recurrent `h,c[2,1,64]`, scalar int64 `sr=16000`, input `[1,512]`, one ordered stateful call per window; no 64-sample context and state always resets before the segment. Current app Faster-Whisper v6 probability engine uses a context-bearing 576-column tensor and a different state/tensor ABI. Passing the same threshold presets to it is **not** a default desktop detector port. Probability-to-span mapping is shared and separately testable because its boundary protocol is identical. A real exact detector slice would need a separate Android ORT v4 reader with validated tensor metadata, model provenance and license, and opt-in QA before product code changes.

The differential oracle imports only SHA-pinned public oracle program sources and verifies the exact two VAD models and licensed neutral FLEURS PCM before execution. Compile with Kotlin 2.0.21 against unchanged StudioSileroV6Spans.kt. Use a small local v4.0 file matching the pinned repository Git blob, existing Faster-Whisper v6 renamed `silero_vad_v6.onnx`, and preloaded NumPy/ONNX Runtime:
```sh
kotlinc Probe.kt /path/to/StudioSileroV6Spans.kt -include-runtime -d probe.jar
python3 oracle.py /pinned/vad.py /pinned/silero_vad_adapter.py /pinned/faster_whisper_vad.py /pinned/v4.onnx /pinned/silero_vad_v6.onnx /licensed/neutral-ja.f32 java -cp probe.jar com.studiosubtitle.ProbeKt
```
The printed columns after each mode are count / summed speech samples / adjacent overlap samples. They describe these fixtures only, not detector accuracy, Android speed, or full Balanced parity.

Host differential: **36 exact Kotlin/Python sample-span comparisons**, including fixed equal-probability, padding, short silence, and forced long-split streams. On the real ORT inputs (balanced sensitivity), model v4 vs bundled v6 yielded: neutral 4/149504/0 versus 2/128000/0; quiet 3/111104/0 versus 2/126976/0; seeded Gaussian noise 0/0/0 on both; long split 11/402944/0 versus 6/376576/0. All fixtures had zero adjacent overlap; zero overlap is not asserted for untested options. Hence the shared span math is verified, but the probability frontends do not match and no version should be relabeled. Exact v4 file 1,807,522 bytes, SHA256 `a35ebf52fd3ce5f1469b2a36158dba761bc47b973ea3382b3186ca15b1f5af28`, Git blob `e6db48d6e2a0797a2ec173c008384f7710189344`. No model bytes, user media, or app files staged; V4 Android/JNI or inference-time budget unmeasured.
