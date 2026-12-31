"""Prepare only official weights and an original Japanese speech fixture in runner temp."""
import gzip
import hashlib
import pathlib
import subprocess
import sys
import urllib.request
import wave

REV = "0b8ad96c026b90e3d47e20fa2b3d7b0c87a68239"
PINS = (
    ("ja.tzf.gz", 38764152, "a45ae9ceefd835f445129186d305162ee40a2c7603b2c8bd762e4a51cbb303d7",
     43302166, "a26b9d0a81371d26fd8bb53feff6488051496d9843da86a74f5838dc560b6da8"),
    ("silero_vad.onnx.gz", 1936861, "4f4fd094f7d05a852d037c5c190c91fd2c0b87047f4f788da63ad7322e7fbc13",
     2204103, "f6f4407b41e05e277e7f5cfd9b9ae957b1dfe763c6076a934734c0b448e09b31"),
)

def copy_verified(source, path, size, sha):
    h = hashlib.sha256()
    count = 0
    with path.open("xb") as result:
        while block := source.read(128 * 1024):
            count += len(block)
            assert count <= size, f"{path.name} exceeded pin"
            h.update(block)
            result.write(block)
    assert count == size and h.hexdigest() == sha, f"{path.name} failed pin"
    print(f"VERIFIED {path.name} {count} {sha}", flush=True)

def main():
    out = pathlib.Path(sys.argv[1]).resolve()
    out.mkdir(exist_ok=False, parents=True)
    for name, size, sha, raw_size, raw_sha in PINS:
        with urllib.request.urlopen(f"https://huggingface.co/TelegramMessenger/TinyASR/resolve/{REV}/models/{name}", timeout=120) as origin:
            copy_verified(origin, out / name, size, sha)
        with gzip.open(out / name, "rb") as raw:
            copy_verified(raw, out / name.removesuffix(".gz"), raw_size, raw_sha)

    # Original, neutral text; synthesize it at test time. No recordings, songs or model artifacts committed.
    phrase = out / "sentence.txt"
    phrase.write_text("今日はいい天気です。明日は図書館へ行きます。", encoding="utf-8")
    voices = sorted(pathlib.Path("/usr/share").rglob("*mei_normal.htsvoice"))
    if not voices:
        voices = sorted(pathlib.Path("/usr/share").rglob("nitech_jp_atr503_m001.htsvoice"))
    assert voices, "No packaged Open JTalk Japanese voice installed"
    dictionaries = [p.parent for p in pathlib.Path("/var/lib/mecab/dic").rglob("sys.dic") if "open-jtalk" in str(p)]
    dictionaries += [p.parent for p in pathlib.Path("/usr/share").rglob("sys.dic") if "open-jtalk" in str(p)]
    assert dictionaries, "No Open JTalk dictionary installed"
    print(f"SPEECH_SYNTHESIS voice={voices[0]} dictionary={dictionaries[0]}", flush=True)
    subprocess.run(["open_jtalk", "-x", str(dictionaries[0]), "-m", str(voices[0]),
                    "-ow", str(out / "speech.wav"), str(phrase)], check=True)
    # Add quiet context while preserving speech. ffmpeg emits a conventional WAV;
    # rewrap through Python wave to enforce StudioMedia's exact 44-byte PCM header.
    subprocess.run(["ffmpeg", "-hide_banner", "-loglevel", "error", "-i", str(out / "speech.wav"),
                    "-af", "adelay=700,apad=pad_dur=1.2", "-ar", "16000", "-ac", "1",
                    "-f", "s16le", str(out / "speech.pcm")], check=True)
    pcm = (out / "speech.pcm").read_bytes()
    assert 32000 * 3 < len(pcm) < 32000 * 20 and len(pcm) % 2 == 0
    import struct
    samples = struct.unpack(f"<{len(pcm)//2}h", pcm)
    assert max(abs(s) for s in samples) > 1000 and sum(s != 0 for s in samples) > 16000
    with wave.open(str(out / "canonical.wav"), "wb") as wav:
        wav.setnchannels(1)
        wav.setsampwidth(2)
        wav.setframerate(16000)
        wav.writeframes(pcm)
    assert (out / "canonical.wav").stat().st_size == len(pcm) + 44
    print(f"ORIGINAL_SPEECH samples={len(samples)} duration_s={len(samples)/16000}", flush=True)

if __name__ == "__main__":
    main()
