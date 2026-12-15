"""Exercise real Android project persistence and UI with precomputed synthetic cues."""
import hashlib
import json
import pathlib
import re
import struct
import tempfile
import subprocess
import time
import xml.etree.ElementTree as ET

PKG = "com.studiosubtitle"
OUT = pathlib.Path("studio-translation-results")
OUT.mkdir(exist_ok=True)
ROOT = "files/studio/projects"
TITLE = "Translation QA.wav"
ID = "translation-qa"
JP = [{"start": 500, "end": 1700, "text": "おはようございます。"},
      {"start": 1850, "end": 3500, "text": "駅はどこですか？"}]
EN = [{"start": 500, "end": 1700, "text": "Good morning."},
      {"start": 1850, "end": 3500, "text": "Where is the station?"}]


def adb(*args, content=None, check=True):
    r = subprocess.run(["adb", *args], capture_output=True, text=True, input=content, timeout=25)
    if check and r.returncode:
        raise RuntimeError(f"adb {args}: {r.stdout} {r.stderr}")
    return r.stdout


def note(line):
    print(line, flush=True)
    with (OUT / "qa-results.txt").open("a", encoding="utf-8") as f:
        f.write(line + "\n")


def capture(name):
    p = OUT / (name + ".png")
    with p.open("wb") as f:
        subprocess.run(["adb", "exec-out", "screencap", "-p"], check=True, timeout=20, stdout=f)
    assert p.read_bytes().startswith(b"\x89PNG\r\n\x1a\n")
    note("Captured " + p.name)


def nodes():
    xml = "/sdcard/translation-qa-state.xml"
    adb("shell", "rm", "-f", xml)
    if xml not in adb("shell", "uiautomator", "dump", xml, check=False):
        return []
    try:
        return list(ET.fromstring(adb("shell", "cat", xml, check=False)).iter("node"))
    except ET.ParseError:
        return []


def pos(n):
    return tuple(map(int, re.findall(r"\d+", n.get("bounds", ""))))


def hit(needle, n):
    return needle.casefold() in (n.get("text", "").casefold(), n.get("content-desc", "").casefold())


def wait(needle, *, scroll=False):
    items = []
    for attempt in range(8):
        items = nodes()
        found = [node for node in items if hit(needle, node)]
        if found:
            return found
        if scroll and attempt < 4:
            adb("shell", "input", "swipe", "450", "1450", "450", "650", "340")
        time.sleep(.35)
    raise AssertionError(f"Missing {needle!r}. Screen: {[i.get('text') for i in items if i.get('text')]}")


def tap(needle, *, scroll=False):
    x0, y0, x1, y1 = max((pos(n) for n in wait(needle, scroll=scroll) if len(pos(n)) == 4), key=lambda p: p[3])
    adb("shell", "input", "tap", str((x0+x1)//2), str((y0+y1)//2))
    time.sleep(.4)


def back():
    adb("shell", "input", "keyevent", "KEYCODE_BACK")
    time.sleep(.45)


def force_stop():
    adb("shell", "am", "force-stop", PKG)


def local_write(suffix, obj):
    # Use run-as in the disposable debug app only; no content provider fixture or APK code is changed.
    name = f"{ROOT}/{ID}{suffix}"
    raw = json.dumps(obj, ensure_ascii=False, separators=(",", ":"))
    # ADB exec-in does not reliably keep stdout attached when stdin closes.
    # Transfer a fixture owned by the shell, then pipe it into the debug UID.
    remote = "/data/local/tmp/studio-translation-fixture.json"
    with tempfile.TemporaryDirectory() as directory:
        local = pathlib.Path(directory) / "fixture.json"
        local.write_text(raw, encoding="utf-8")
        adb("push", str(local), remote)
    adb("shell", f"cat {remote} | run-as {PKG} tee {name} >/dev/null")
    adb("shell", "rm", "-f", remote)
    payload = adb("shell", "run-as", PKG, "cat", name)
    assert json.loads(payload) == obj, f"Fixture verification failed for {name}"


def cue_revision(cues):
    h = hashlib.sha256()
    ordered = sorted(cues, key=lambda c: c["start"])
    h.update(struct.pack(">q", len(ordered)))
    for cue in ordered:
        t = cue["text"].encode()
        h.update(struct.pack(">qqq", cue["start"], cue["end"], len(t)))
        h.update(t)
    return h.hexdigest()


def reopen_in_export():
    adb("shell", "am", "start", "-W", "-n", PKG + "/.MainActivity")
    wait("Workspace")
    tap("Export")
    wait("EXPORT & DELIVERY")
    tap(TITLE)
    wait("SUBTITLE TRACKS", scroll=True)


def expect_document_name(name):
    # Storage Access Framework is real; check the system editor's proposed filename, then cancel.
    wait(name)
    capture("filename-" + name.replace(" ", "-"))
    back()


try:
    note("Android 15 x86_64. Synthetic JP/EN cue files, real app persistence/UI; no translation inference.")
    adb("install", "-r", "-g", "app/build/outputs/apk/debug/app-debug.apk")
    adb("shell", "pm", "clear", PKG)
    adb("shell", "run-as", PKG, "mkdir", "-p", ROOT)
    local_write(".json", {"id": ID, "uri": "content://qa.invalid/unused.wav", "title": TITLE,
                          "track": 0, "mode": "AUDIO", "fingerprint": ID, "opened": 1})
    local_write(".cues", JP)
    reopen_in_export()
    wait("Save Japanese SRT", scroll=True)
    tap("Translate to English", scroll=True)
    wait("Download the offline translator?")
    capture("01-download-consent")
    tap("Not now")

    force_stop()
    track = {"version": 1, "japaneseRevision": cue_revision(JP), "model": "QA fixture",
             "contextLines": 2, "cues": EN}
    local_write(".en.cues", track)
    reopen_in_export()
    wait("English · 2 cues · saved in this project", scroll=True)
    tap("View English", scroll=True)
    wait("English track")
    wait("Good morning.")
    wait("Where is the station?")
    capture("02-reopened-english")
    back()
    tap("Save Japanese SRT", scroll=True)
    expect_document_name("Translation QA.ja.srt")
    tap("Save English SRT", scroll=True)
    expect_document_name("Translation QA.en.srt")
    note("PASS: Japanese and English opened after force-stop, separate SAF names, and saved English preview.")

    force_stop()
    revised = [dict(c) for c in JP]
    revised[1]["text"] = "出口はどこですか？"
    local_write(".cues", revised)
    assert json.loads(adb("shell", "run-as", PKG, "cat", f"{ROOT}/{ID}.en.cues")) == track
    reopen_in_export()
    wait("Japanese changed. The earlier English track is kept separately.", scroll=True)
    wait("Update English", scroll=True)
    tap("View English", scroll=True)
    wait("Earlier English track")
    wait("Where is the station?")
    capture("03-previous-english")
    back()
    tap("Save previous English SRT", scroll=True)
    expect_document_name("Translation QA.previous.en.srt")
    assert json.loads(adb("shell", "run-as", PKG, "cat", f"{ROOT}/{ID}.cues")) == revised
    assert json.loads(adb("shell", "run-as", PKG, "cat", f"{ROOT}/{ID}.en.cues")) == track
    note("PASS: editing Japanese on disk did not overwrite English; reopening flagged it stale and exposed the previous English filename.")
except Exception as e:
    note("FAIL: " + str(e))
    try:
        capture("99-failure")
    except Exception:
        pass
    raise
finally:
    adb("shell", "pm", "clear", PKG, check=False)
