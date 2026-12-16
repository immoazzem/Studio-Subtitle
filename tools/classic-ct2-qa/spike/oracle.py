import json
from pathlib import Path
import sys
import numpy as np
import ctranslate2

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT))
from feature_extractor import FeatureExtractor
pcm = np.fromfile(ROOT / "fixture/neutral-ja.f32", dtype="<f4")
assert pcm.shape[0] <= 480000
features = FeatureExtractor()(pcm)
mel = np.zeros((80,3000), dtype="<f4")
mel[:, :features.shape[-1]] = features
mel.tofile(ROOT / "fixture/mel.f32")
tokenizer = json.loads((ROOT / "model/tokenizer.json").read_text())
specials = {t["content"]: t["id"] for t in tokenizer["added_tokens"]}
prompt = [specials[t] for t in ("<|startoftranscript|>", "<|ja|>", "<|transcribe|>")]
(ROOT / "fixture/prompt.txt").write_text(" ".join(map(str,prompt))+"\n")
model=ctranslate2.models.Whisper(str(ROOT/"model"),device="cpu",compute_type="float32",intra_threads=1)
result=model.generate(ctranslate2.StorageView.from_array(mel[None]), [prompt], beam_size=1, max_length=64,
        return_scores=True, return_no_speech_prob=True)[0]
print(ctranslate2.__version__, result.sequences_ids, result.scores, result.no_speech_prob)
print(result.sequences)
assert result.sequences_ids[0]
(ROOT/"fixture/oracle.json").write_text(json.dumps({
    "ids":result.sequences_ids[0],"score":result.scores[0],"no_speech":result.no_speech_prob,
},ensure_ascii=False))
