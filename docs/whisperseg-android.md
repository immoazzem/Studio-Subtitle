# Optional WhisperSeg detector for ChronosJAV

Under Pipeline choose **ChronosJAV · Anime-Whisper + WhisperSeg** or
**ChronosJAV · Qwen3-ASR + WhisperSeg**. The extra 119 MB ONNX model is shared
by those two presets. Existing recognition downloads are reused. FireRed and
the existing project settings are unchanged.

This is the original [TransWithAI detector and pinned weights](https://huggingface.co/TransWithAI/Whisper-Vad-EncDec-ASMR-onnx/tree/6ac29e2cbf2f4f8e9b639861766a8639dd666e9c).
It runs fully locally with ONNX Runtime CPU, standardized 80-bin Whisper
features, and 20 ms frame probabilities. Neither audio nor subtitles are
uploaded. Android uses bounded 30-second detector windows and preserves the
original audio timeline. It does not yet have desktop Semantic scenes, TEN,
or alternate ChronosJAV timing models. Text recognition still uses the
current Android Anime-Whisper Q5 or Qwen3-ASR Q4_K backend.

The detector does not rate the correctness of a transcript. More detected
speech can mean more quiet dialogue or more false detections. Test the
same inputs against FireRed on the target phone before selecting a default.
