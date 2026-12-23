"""Pinned Japanese tokenizer + Faster-Whisper oracle over explicitly synthetic DTW paths."""
import argparse
from pathlib import Path
from types import SimpleNamespace
import numpy as np
from run_large_v2 import inputs, method, pinned_ast, verify_files, SIDECARS
from word_mapper_parity import verify_word_mapper

def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("bundle",type=Path)
    p.add_argument("upstream",type=Path)
    p.add_argument("mapper",type=Path)
    a=p.parse_args()
    verify_files(a.bundle,SIDECARS)
    tok,_,prompt=inputs(a.bundle,a.upstream)
    oracle=method(pinned_ast(a.upstream,"transcribe.py"),"find_alignment",{"np":np})
    samples=["今日はいい天気ですね。", "明日、東京駅で会いましょう！", "日本語とEnglishのテストです。", "猫が窓のそばで寝ています。"]
    group_total=token_total=0
    for sentence in samples:
        tokens=tok.encode(sentence)
        assert tokens and all(t<tok.eot for t in tokens)
        n=len(tokens)
        # Every row including EOT begins at a known monotonically increasing frame,
        # with repeated rows to exercise first-frame selection.
        pairs=[(t,f) for t in range(n) for f in (3*t,3*t+1,3*t+2)]+[(n,3*n)]
        assert pairs[-1][1] <= 450
        probs=[float(np.float32((i%9+1)/10)) for i in range(n)]
        class SyntheticAlign:
            def align(self,encoder,tokens_arg,text_tokens,num_frames,*,median_filter_width):
                assert tokens_arg==prompt and text_tokens==[tokens] and num_frames==900 and median_filter_width==7
                return [SimpleNamespace(alignments=pairs,text_token_probs=probs)]
        words,=oracle(SimpleNamespace(model=SyntheticAlign(),tokens_per_second=50),tok,[tokens],None,900)
        group_total += verify_word_mapper(a.mapper,pairs,probs,words,tokens)
        token_total += n
    print(f"PINNED_TOKENIZER_SYNTHETIC_ALIGNMENT_PASS samples={len(samples)} tokens={token_total} groups={group_total}")

if __name__=="__main__": main()
