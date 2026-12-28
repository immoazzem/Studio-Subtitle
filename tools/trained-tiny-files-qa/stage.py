"""Disposable debug-only row; no existing entry, model pin or Fidelity diagnostic is replaced."""
import os, shutil
from pathlib import Path
if os.environ.get("GITHUB_ACTIONS") != "true" or os.environ.get("GITHUB_REF") != "refs/heads/qa/trained-tiny-files":
    raise SystemExit("Only for the isolated trained Tiny Files workflow")
src=Path("app/src/main/java/com/studiosubtitle")
def replace(file, before, after, count=1):
    p=src/file; s=p.read_text(); assert s.count(before)==count,(str(p),before,s.count(before))
    p.write_text(s.replace(before,after))

# Append, never renumber or replace existing entries. Distinct production-incompatible identity.
replace("NativeAsr.kt",";\n\n    val isChronos",',\n    QaTrainedTiny("qa-trained-tiny-crispasr", "Whisper Tiny (QA only)", setOf("ggml-tiny.bin"));\n\n    val isChronos')
replace("NativeAsr.kt","NativeRecipe.WhisperTurbo, NativeRecipe.WhisperLarge, NativeRecipe.Kotoba ->",
        "NativeRecipe.WhisperTurbo, NativeRecipe.WhisperLarge, NativeRecipe.Kotoba, NativeRecipe.QaTrainedTiny ->",3)
replace("StudioPresets.kt",";\n\n    val detector:",''',
    QaTrainedTiny("Whisper Tiny (QA only)", "F16 · test only", NativeRecipe.QaTrainedTiny,
        StudioModels.Model("ggml-tiny.bin",
            "https://huggingface.co/ggerganov/whisper.cpp/resolve/fb5ed9369c26eaf08392504d8446da431e0fffb9/ggml-tiny.bin",
            77691713, "be07e048e1e599ad46341c8d2a135645097a538221678b7acdd1b1919c6e1b21"));

    val detector:''')
replace("StudioPresetPicker.kt","private fun StudioPreset.summary(): String = when (this) {",
        'private fun StudioPreset.summary(): String = when (this) {\n    StudioPreset.QaTrainedTiny -> "Trained multilingual Tiny for this disposable QA run only."')
target=Path("app/src/androidTest/java/com/studiosubtitle/TrainedTinyFilesTest.kt")
assert not target.exists(); shutil.copyfile(Path(__file__).with_name(target.name),target)
