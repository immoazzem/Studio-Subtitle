from pathlib import Path
import re, subprocess, time
import xml.etree.ElementTree as ET
p = Path("studio-performance-results")
p.mkdir(exist_ok=True)
adb = ["adb", "-s", "emulator-5554"]
def run(*args):
    return subprocess.run(adb + list(args), check=True, capture_output=True, timeout=25).stdout
def nodes():
    run("shell", "uiautomator", "dump", "/sdcard/studio-perf.xml")
    return list(ET.fromstring(run("shell", "cat", "/sdcard/studio-perf.xml")).iter("node"))
run("install", "-r", "-g", "app/build/outputs/apk/debug/app-debug.apk")
run("shell", "am", "start", "-W", "-n", "com.studiosubtitle/.MainActivity")
for _ in range(8):
    n = next((n for n in nodes() if n.get("text") == "Stats"), None)
    if n is not None:
        x0, y0, x1, y1 = map(int, re.findall(r"\d+", n.get("bounds")))
        run("shell", "input", "tap", str((x0+x1)//2), str((y0+y1)//2))
        break
    time.sleep(1)
else:
    raise AssertionError("Could not find Stats on the Studio workspace")
time.sleep(5)
texts = {n.get("text") for n in nodes() if n.get("text")}
p.joinpath("studio-performance-grid-top.png").write_bytes(run("exec-out", "screencap", "-p"))
assert {"APP CPU", "CPU CORES"} <= texts
assert any(re.search(r"\d+ logical available", t) for t in texts), "Missing real logical core count"
assert "LIVE" in texts
all_texts = set(texts)
for _ in range(3):
    run("shell", "input", "swipe", "450", "1700", "450", "650", "500")
    all_texts.update(n.get("text") for n in nodes() if n.get("text"))
wanted = {"APP CPU", "CPU CORES", "DEVICE GPU", "APP RAM", "SYSTEM RAM", "BATTERY", "BATTERY TEMP", "THERMAL STATUS", "Copy debug log"}
print(sorted(all_texts))
assert not wanted-all_texts, f"Missing after scrolling: {wanted-all_texts}"
p.joinpath("studio-performance-grid-bottom.png").write_bytes(run("exec-out", "screencap", "-p"))
print("PASS: all eight performance cards, logical cores, and Copy debug log are reachable")
