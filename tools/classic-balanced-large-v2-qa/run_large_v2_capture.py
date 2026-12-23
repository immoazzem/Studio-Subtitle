"""Offline host smoke of pinned large-v2 assets and a real Japanese word alignment call."""
import argparse
import ast
import hashlib
import json
import math
import resource
import runpy
import time
from pathlib import Path
from types import SimpleNamespace

import ctranslate2
import numpy as np
import tokenizers
from large_v2_contract import verify_files, MODEL_FILE, SIDECARS, MODEL_REVISION
from cta1_capture import encode_cta1, write_new

PINS = {
    "tokenizer.py": "d75bbd7f207fca9d61b2bae7388e32b046f43019",
    "transcribe.py": "51eb1c505bf1aa5d3a9fb5b7d2cd9811845b6558",
    "feature_extractor.py": "cfa3aee28bb2e6d08793d32d2dbd66190ce12415",
}
PCM_SHA256 = "826a0088803dc1b4d095c5e804921d9778864540ffffd83fb3f2f3e7a38f7ebd"

def pinned_ast(path, name):
    b = (path / name).read_bytes()
    assert hashlib.sha1(f"blob {len(b)}\0".encode() + b).hexdigest() == PINS[name], name
    return ast.parse(b)

def method(tree, name, env):
    node = next(n for n in ast.walk(tree) if isinstance(n, ast.FunctionDef) and n.name == name)
    code = compile(ast.Module(body=[node], type_ignores=[]), f"<pinned {name}>",
                   "exec", flags=0x1000000, dont_inherit=True)
    exec(code, env)
    return env[name]

def inputs(sidecars, upstream):
    trees = {name: pinned_ast(upstream, name) for name in PINS}
    tokenizer = runpy.run_path(str(upstream / "tokenizer.py"))["Tokenizer"]
    tok = tokenizer(tokenizers.Tokenizer.from_file(str(sidecars/"tokenizer.json")),
                    True, task="transcribe", language="ja")
    dt = trees["transcribe.py"]
    suppression = method(dt, "get_suppressed_tokens", {})(tok, [-1])
    prompt = method(dt, "get_prompt", {})(SimpleNamespace(max_length=448), tok, [], without_timestamps=False)
    baseline = tuple(json.loads((sidecars/"config.json").read_text())["suppress_ids"])
    assert prompt == [50258, 50266, 50359]
    assert len(suppression) == 88 and tok.eot not in suppression and tok.sot in suppression
    print(f"BALANCED_LARGE_V2_OPTIONS suppression={len(suppression)} "
          f"ct2_default_same={int(set(suppression)==set(baseline))} "
          f"suppression_sha256={hashlib.sha256(','.join(map(str,suppression)).encode()).hexdigest()}",
          flush=True)
    return tok, suppression, prompt

def parse_args(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    for positional in ("bundle", "upstream", "fixture"):
        parser.add_argument(positional, type=Path)
    parser.add_argument("--options-only", action="store_true")
    parser.add_argument("--compute-type", choices=("float32", "int8_float32"), default="float32")
    parser.add_argument("--cta1-out", type=Path)
    return parser.parse_args(argv)

def open_whisper(bundle, compute_type):
    whisper = ctranslate2.models.Whisper(str(bundle), device="cpu", compute_type=compute_type, intra_threads=4)
    if whisper.compute_type != compute_type:
        raise RuntimeError(f"Expected {compute_type}, got effective compute type {whisper.compute_type}")
    return whisper

def main():
    args = parse_args()
    if not __debug__:
        raise RuntimeError("Run pinned QA without -O")
    if args.options_only and args.cta1_out is not None:
        raise ValueError("Capture requires actual CT2 inference")
    bundle, upstream, fixture = args.bundle, args.upstream, args.fixture
    assert ctranslate2.__version__ == "4.8.3" and tokenizers.__version__ == "0.21.4"
    verify_files(bundle, SIDECARS)
    tok, suppression, prompt = inputs(bundle, upstream)
    if args.options_only:
        return
    verify_files(bundle, (MODEL_FILE,))
    data = fixture.read_bytes()
    assert hashlib.sha256(data).hexdigest() == PCM_SHA256
    x = np.frombuffer(data, dtype="<f4")
    assert 0 < len(x) < 480000 and np.isfinite(x).all()
    fe = runpy.run_path(str(upstream/"feature_extractor.py"))["FeatureExtractor"]()
    feats = np.ascontiguousarray(fe(np.pad(x,(0,480000-len(x))))[:,:3000][None,:,:], dtype=np.float32)
    assert feats.shape == (1,80,3000) and np.isfinite(feats).all()
    before = time.monotonic()
    whisper = open_whisper(bundle, args.compute_type)
    assert whisper.is_multilingual and whisper.n_mels == 80
    encoded = whisper.encode(ctranslate2.StorageView.from_array(feats))
    result, = whisper.generate(encoded, [prompt], beam_size=2, patience=1.2, length_penalty=1.0,
        repetition_penalty=1.5, no_repeat_ngram_size=3, max_length=448,
        return_scores=True, return_no_speech_prob=True, suppress_blank=True,
        suppress_tokens=suppression, max_initial_timestamp_index=50)
    seq, = result.sequences_ids
    score, = result.scores
    assert 0 <= result.no_speech_prob <= .65 and math.isfinite(score)
    frames = len(x)//160
    timestamps = [t-tok.timestamp_begin for t in seq if t>=tok.timestamp_begin]
    assert len(timestamps)>=2 and timestamps == sorted(timestamps)
    # Feed the same decoded text tokens into the original CT2 alignment kernel.
    text = [t for t in seq if t < tok.eot]
    assert text
    class AuditedAlign:
        def __init__(self):
            self.pair_count = 0
            self.pairs = None
            self.probs = None
        def align(self, encoder, tokens, text_tokens, num_frames, *, median_filter_width):
            assert tokens == prompt and text_tokens == [text] and num_frames == frames
            assert median_filter_width == 7
            res, = whisper.align(encoder, tokens, text_tokens, num_frames,
                                 median_filter_width=median_filter_width)
            pairs = list(res.alignments)
            probs = res.text_token_probs
            assert len(probs) == len(text) and all(0 <= p <= 1 for p in probs)
            assert pairs and pairs == sorted(pairs)
            assert all(0 <= t <= len(text) and 0 <= f <= frames//2 for t, f in pairs)
            self.pair_count = len(pairs)
            self.pairs = pairs
            self.probs = list(probs)
            return [res]

    audited = AuditedAlign()
    oracle = pinned_ast(upstream, "transcribe.py")
    seek = method(oracle, "find_alignment", {"np": np})
    words, = seek(SimpleNamespace(model=audited, tokens_per_second=50),
                  tok, [text], encoded, frames)
    assert words and [t for w in words for t in w["tokens"]] == text
    assert all(0 <= w["start"] <= w["end"] <= len(x)/16000 for w in words)
    assert [w["start"] for w in words] == sorted(w["start"] for w in words)
    if args.cta1_out is not None:
        packet = encode_cta1(seq, score, result.no_speech_prob, audited.probs, audited.pairs, frames)
        write_new(args.cta1_out, packet)
        print(f"BALANCED_HOST_CTA1 bytes={len(packet)} sha256={hashlib.sha256(packet).hexdigest()} samples={len(x)} compute_type={whisper.compute_type}", flush=True)
    print(f"BALANCED_LARGE_V2_HOST_SMOKE_PASS revision={MODEL_REVISION} compute_type={whisper.compute_type} "
        f"tokens={len(text)} timestamps={len(timestamps)} align_pairs={audited.pair_count} words={len(words)} duration_ms={len(x)//16} "
        f"host_peak_rss_kib={resource.getrusage(resource.RUSAGE_SELF).ru_maxrss} no_speech={result.no_speech_prob:.6f} seconds={time.monotonic()-before:.1f}", flush=True)

if __name__ == "__main__":
    main()
