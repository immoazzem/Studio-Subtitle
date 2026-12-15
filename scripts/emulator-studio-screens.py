"""Actual UI smoke test using Android's adb and uiautomator on an isolated emulator."""
import pathlib
import re
import subprocess
import time
import xml.etree.ElementTree as ET

PKG = "com.studiosubtitle"
ACTIVITY = PKG + "/.MainActivity"
OUT = pathlib.Path("studio-screens")
OUT.mkdir(exist_ok=True)
REPORT = OUT / "qa-results.txt"

def note(line):
    print(line, flush=True)
    with REPORT.open("a", encoding="utf-8") as f:
        f.write(line + "\n")

def cmd(*args, check=True):
    result = subprocess.run(["adb", *args], capture_output=True, text=True, timeout=35)
    if check and result.returncode:
        raise RuntimeError("adb " + " ".join(args) + ": " + result.stderr.strip())
    return result.stdout

def read_nodes():
    cmd("shell", "uiautomator", "dump", "/sdcard/studio-qa-window.xml", check=False)
    raw = cmd("shell", "cat", "/sdcard/studio-qa-window.xml", check=False)
    if not raw.startswith("<?xml"):
        return []
    return list(ET.fromstring(raw).iter("node"))

def find(label, timeout=22, contains=False):
    deadline = time.monotonic() + timeout
    last = []
    while time.monotonic() < deadline:
        last = read_nodes()
        for n in last:
            for key in ("text", "content-desc"):
                word = n.get(key, "")
                if (label.casefold() in word.casefold()) if contains else (label.casefold() == word.casefold()):
                    return n
        time.sleep(.35)
    texts = [n.get("text") for n in last if n.get("text")]
    raise AssertionError(f"Could not find {label!r}; screen labels: {texts}")

def tap(label, timeout=22):
    n = find(label, timeout)
    x0,y0,x1,y1 = map(int, re.findall(r"\d+", n.get("bounds", "")))
    cmd("shell", "input", "tap", str((x0+x1)//2), str((y0+y1)//2))
    time.sleep(.3)
    return (x0+x1)//2,(y0+y1)//2

def stable_key(name):
    cmd("shell", "input", "keyevent", name)
    time.sleep(.45)

def capture(filename):
    p = OUT / (filename + ".png")
    with p.open("wb") as f:
        subprocess.run(["adb", "exec-out", "screencap", "-p"], check=True, timeout=20, stdout=f)
    assert p.read_bytes().startswith(b"\x89PNG\r\n\x1a\n"), f"No screenshot: {p}"
    note("Captured " + p.name)

def launch():
    cmd("shell", "am", "start", "-W", "-n", ACTIVITY)

note("Android 15 x86_64 emulator. The UI-test APK runs the release's Kotlin/Compose app code without the ARM64 native ASR binary. Metrics are emulated, not Galaxy S24 Ultra readings.")
cmd("install", "-r", "-g", "app/build/outputs/apk/debug/app-debug.apk")
cmd("shell", "pm", "grant", PKG, "android.permission.POST_NOTIFICATIONS")
launch()
find("New project")
capture("01-Studio")
tap("Choose preset")
find("Transcription presets")
capture("02-Transcription-presets")
tap("Done")
tap("Theme")
find("App theme")
capture("03-Theme-picker")
tap("Violet")
stable_key("KEYCODE_BACK")
find("New project")
capture("04-Violet-theme")
cmd("shell", "am", "force-stop", PKG)
launch()
find("New project")
pref = cmd("shell", "run-as", PKG, "cat", "shared_prefs/studio-appearance.xml")
assert 'VIOLET' in pref, "Selected theme was not persisted."
note("PASS: Violet remained stored after restarting the app process.")
stats_x, stats_y = tap("Stats")
time.sleep(3)
capture("05-Performance")
cmd("shell", "input", "tap", str(stats_x), str(stats_y))
time.sleep(.5)
try:
    cmd("emu", "network", "speed", "16000:16000", check=False)
    tap("Download models")
    def active_notice():
        state = cmd("shell", "dumpsys", "notification")
        return any("pkg=com.studiosubtitle" in line and "id=31934" in line for line in state.splitlines())
    for _ in range(20):
        if active_notice(): break
        time.sleep(.5)
    time.sleep(3)
    capture("06-Live-download")
    stable_key("KEYCODE_HOME")
    if not active_notice():
        raise AssertionError("Studio's own ongoing job notification was not found after pressing Home.")
    note("PASS: Studio's ongoing background notification was present after pressing Home.")
    cmd("shell", "cmd", "statusbar", "expand-notifications")
    time.sleep(1)
    capture("07-After-Home-notifications")
    cmd("shell", "cmd", "statusbar", "collapse")
    launch()
    time.sleep(1)
    capture("08-Reopened-download")
    assert active_notice(), "The active download notification disappeared on reopening."
    note("PASS: reopening Studio left the same active download notification in place.")
except Exception as e:
    capture("99-Download-check-state")
    note("FAIL: " + str(e))
    raise
finally:
    # This test emulator is disposable. Do not download an entire ASR model.
    cmd("shell", "pm", "clear", PKG, check=False)
