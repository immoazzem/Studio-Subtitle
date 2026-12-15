"""UI assertions on a disposable Android 15 emulator, never on a personal device."""
import pathlib
import re
import subprocess
import time
import xml.etree.ElementTree as ET

PKG = "com.studiosubtitle"
OUT = pathlib.Path("studio-nav-results")
OUT.mkdir(exist_ok=True)
XML = "/sdcard/studio-nav-qa.xml"
HEADINGS = {"Studio": "Workspace", "Pipeline": "CURRENT PIPELINE",
            "Queue": "BATCH WORKSPACE", "Export": "EXPORT & DELIVERY"}


def note(line):
    print(line, flush=True)
    with (OUT / "qa-results.txt").open("a", encoding="utf-8") as f:
        f.write(line + "\n")


def adb(*args, check=True):
    result = subprocess.run(["adb", *args], capture_output=True, text=True, timeout=28)
    if check and result.returncode:
        raise RuntimeError(f"adb {args}: {result.stdout} {result.stderr}")
    return result.stdout


def read_nodes():
    # Do not check an old XML snapshot if a busy device fails the current dump.
    adb("shell", "rm", "-f", XML)
    dumped = adb("shell", "uiautomator", "dump", XML)
    if XML not in dumped:
        return []
    raw = adb("shell", "cat", XML, check=False)
    try:
        return list(ET.fromstring(raw).iter("node"))
    except ET.ParseError:
        return []


def labels(nodes):
    return {n.get(key, "").strip().casefold() for n in nodes for key in ("text", "content-desc")}


def wait(*wanted, absent=(), timeout=26):
    deadline = time.monotonic() + timeout
    seen = set()
    while time.monotonic() < deadline:
        nodes = read_nodes()
        seen = labels(nodes)
        if all(x.casefold() in seen for x in wanted) and not any(x.casefold() in seen for x in absent):
            return nodes
        time.sleep(.25)
    raise AssertionError(f"Expected {wanted}, excluding {absent}; screen labels: {sorted(seen)}")


def bounds(node):
    return tuple(map(int, re.findall(r"\d+", node.get("bounds", ""))))


def tap(label):
    matches = [n for n in wait(label) if label.casefold() in labels([n]) and len(bounds(n)) == 4]
    # The tab may share its text with a screen header, but nav is always at the bottom.
    x0, y0, x1, y1 = max(map(bounds, matches), key=lambda b: b[3])
    adb("shell", "input", "tap", str((x0+x1)//2), str((y0+y1)//2))
    time.sleep(.25)


def capture(name):
    path = OUT / f"{name}.png"
    with path.open("wb") as target:
        subprocess.run(["adb", "exec-out", "screencap", "-p"], check=True, timeout=16, stdout=target)
    assert path.read_bytes().startswith(b"\x89PNG\r\n\x1a\n"), f"Invalid PNG {path}"
    note(f"Captured {path.name}")


def launch(*extra):
    adb("shell", "am", "start", "-W", "-n", PKG + "/.MainActivity", *extra)


def select(tab, strip):
    tap(tab)
    wait(HEADINGS[tab], strip, absent=tuple(h for t, h in HEADINGS.items() if t != tab))
    note(f"PASS: {tab} showed its own workspace while {strip} remained visible.")


def active_notification():
    return any("pkg=com.studiosubtitle" in line and "id=31934" in line
               for line in adb("shell", "dumpsys", "notification").splitlines())


try:
    note("Real download path: Android 15 x86_64 with network throttling. Native ARM64 ASR is not installed.")
    adb("install", "-r", "-g", "app/build/outputs/apk/debug/app-debug.apk")
    adb("shell", "pm", "clear", PKG)
    adb("shell", "pm", "grant", PKG, "android.permission.POST_NOTIFICATIONS")
    launch()
    wait("Workspace")
    tap("Pipeline")
    wait("CURRENT PIPELINE", "Download selected models")
    adb("emu", "network", "speed", "16000:16000")
    tap("Download selected models")
    wait("CURRENT PIPELINE", "MODEL DOWNLOAD")
    for _ in range(20):
        if active_notification():
            break
        time.sleep(.4)
    else:
        raise AssertionError("Studio's ongoing download notification was not registered.")
    for tab in ["Studio", "Queue", "Export", "Pipeline"]:
        select(tab, "MODEL DOWNLOAD")
        capture("download-" + tab.lower())
    select("Queue", "MODEL DOWNLOAD")
    tap("Job details")
    wait("Back to workspace", "Current stage")
    capture("download-details")
    tap("Back to workspace")
    wait("BATCH WORKSPACE", "MODEL DOWNLOAD", absent=("Back to workspace",))
    note("PASS: closing the download details preserved the Queue tab.")

    adb("shell", "am", "force-stop", PKG)
    adb("shell", "pm", "clear", PKG)
    note("Media UI-only test: simulated state and Japanese cues; no ASR accuracy/device claims.")
    launch("--ez", "studioQaLive", "true")
    wait("LIVE JAPANESE", "ACTIVE JOB", "テストの一行目です。")
    capture("media-studio")
    select("Pipeline", "ACTIVE JOB")
    select("Studio", "ACTIVE JOB")
    wait("LIVE JAPANESE", "テストの一行目です。", "テストの二行目です。")
    capture("media-live-lines")
    select("Export", "ACTIVE JOB")
    tap("Job details")
    wait("Back to workspace", "Current stage")
    tap("Back to workspace")
    wait("EXPORT & DELIVERY", "ACTIVE JOB", absent=("Back to workspace",))
    note("PASS: two Japanese cue updates displayed; closing media details preserved Export.")
except Exception as exc:
    note(f"FAIL: {exc}")
    try:
        capture("last-failure")
    except Exception as capture_exc:
        note(f"Failure screenshot unavailable: {capture_exc}")
    raise
finally:
    adb("shell", "pm", "clear", PKG, check=False)
