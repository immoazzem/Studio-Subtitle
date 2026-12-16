"""Real Storage Access Framework backup/restore on a freshly booted CI AVD only."""
import hashlib
import os
import pathlib
import re
import shlex
import subprocess
import time
import xml.etree.ElementTree as ET

SERIAL = "emulator-5554"
PKG = "com.studiosubtitle"
FILE = "firered-vad.gguf"
BYTES = 2357952
SHA = "72d37db1a5d2a9db386d1452b3f54d13f97bea79710105fc65acd050ea7db600"
URL = ("https://huggingface.co/cstr/firered-vad-GGUF/resolve/"
       "f965baa5daf11f6dbad5fd10068455666980c717/" + FILE)
FOLDER = "Documents"
LOCAL = "/sdcard/" + FOLDER
SAVED = LOCAL + "/" + FILE
STAGING = "/data/local/tmp/studio-qa-" + FILE
XML = "/sdcard/studio-model-backup-qa.xml"
OUT = pathlib.Path("studio-model-backup-results")
OUT.mkdir(exist_ok=True)
ADB = ["adb", "-s", SERIAL]


def adb(*args, check=True):
    r = subprocess.run(ADB + list(args), capture_output=True, text=True, timeout=25)
    if check and r.returncode:
        raise RuntimeError(f"adb {args}: {r.stdout} {r.stderr}")
    return r.stdout


def shell(*args, check=True):
    return adb("shell", shlex.join(args), check=check)


def note(line):
    print(line, flush=True)
    with (OUT / "qa-results.txt").open("a", encoding="utf-8") as f:
        f.write(line + "\n")


def capture(name):
    p = OUT / f"{name}.png"
    with p.open("wb") as f:
        subprocess.run(ADB + ["exec-out", "screencap", "-p"], check=True, timeout=20, stdout=f)
    assert p.read_bytes().startswith(b"\x89PNG\r\n\x1a\n"), f"No valid screenshot: {p}"
    note(f"Captured {p.name}")


def confirm_emulator():
    assert os.getenv("GITHUB_ACTIONS") == "true", "This QA may only clear the app on its GitHub CI emulator."
    assert os.getenv("STUDIO_QA_DISPOSABLE_EMULATOR") == "1"
    assert os.getenv("ANDROID_SERIAL") == SERIAL
    assert adb("emu", "avd", "name").splitlines()[0].strip() == "studio_api35"
    assert shell("getprop", "ro.kernel.qemu").strip() == "1"
    assert shell("getprop", "ro.build.version.sdk").strip() == "35"
    assert shell("getprop", "ro.product.cpu.abi").strip() == "x86_64"


def ui():
    shell("rm", "-f", XML)
    if XML not in shell("uiautomator", "dump", XML, check=False):
        return []
    try:
        return list(ET.fromstring(shell("cat", XML)).iter("node"))
    except ET.ParseError:
        return []


def match(item, n):
    return any(item.casefold() == n.get(key, "").strip().casefold() for key in ("text", "content-desc", "resource-id"))


def bounds(n):
    return tuple(map(int, re.findall(r"\d+", n.get("bounds", ""))))


def look(*names, rounds=7):
    last = []
    for _ in range(rounds):
        last = ui()
        for name in names:
            candidates = [n for n in last if match(name, n) and len(bounds(n)) == 4]
            if candidates:
                return candidates
        time.sleep(.35)
    raise AssertionError(f"No UI node among {names}: {[(n.get('text'), n.get('content-desc')) for n in last if n.get('text') or n.get('content-desc')]}")


def present(name, attempts=2):
    try:
        look(name, rounds=attempts)
        return True
    except AssertionError:
        return False


def tap(*names):
    x0, y0, x1, y1 = max(map(bounds, look(*names)), key=lambda b: b[3])
    shell("input", "tap", str((x0+x1)//2), str((y0+y1)//2))
    time.sleep(.5)


def choose_documents_folder(*visible_target):
    def in_folder():
        rows = ui()
        return any(any(match(name, n) for name in visible_target) for n in rows) or any(
            n.get("text") == FOLDER and n.get("resource-id", "").endswith(":id/toolbar_title") for n in rows)

    if in_folder() and visible_target:
        return
    # On API 35 the system picker can open at the device volume without a drawer.
    if present(FOLDER, attempts=2):
        tap(FOLDER)
        return
    tap("Show roots", "Open navigation drawer", "Navigate up", "Show navigation drawer")
    names = [n.get("text", "") for n in ui()]
    volume = next((name for name in names if name.casefold().startswith(("sdk", "pixel", "internal storage"))), None)
    assert volume, f"No local file volume: {names}"
    tap(volume)
    tap(FOLDER)


def verify_model_by_backing_up_again(copy_count):
    # Independent byte check through the supported app UI avoids adb's restricted
    # view of /sdcard/Android/data; never root the device or bypass storage permissions.
    backup_panel()
    look("FireRed speech detector")
    tap("Save backup")
    choose_documents_folder()
    tap("Use this folder", "USE THIS FOLDER")
    tap("Allow", "ALLOW")
    deadline = time.monotonic() + 45
    while time.monotonic() < deadline:
        copies = shell("find", LOCAL, "-maxdepth", "1", "-name", "firered-vad-*.gguf").splitlines()
        if len(copies) == copy_count:
            for item in copies:
                verify_digest(item, timeout=5)
            return
        time.sleep(.5)
    raise AssertionError(f"Expected {copy_count} additional model copies, found {copies}")


def launch():
    shell("am", "start", "-W", "-n", PKG + "/.MainActivity")
    look("Workspace")


def backup_panel():
    tap("Pipeline")
    tap("Model backups")
    look("MODEL BACKUP", "Restore model files")


def verify_digest(path, *, as_app=False, timeout=45):
    prefix = ["run-as", PKG] if as_app else []
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        digest = shell(*prefix, "sha256sum", path, check=False).split()
        if digest and digest[0] == SHA:
            return
        time.sleep(.6)
    raise AssertionError(f"Pinned SHA-256 did not match: {path} ({digest})")


def select_restore_file(name):
    tap("Restore model files")
    choose_documents_folder(name)
    tap(name)
    # ACTION_OPEN_DOCUMENT may return immediately on a tap or require an explicit button.
    if present("Open", attempts=1):
        tap("Open")


# Assert identity before any potentially destructive adb action, including cleanup.
confirm_emulator()
try:
    note("Real SAF round trip on Android 15 x86_64. No ASR or translation inference.")
    tmp = pathlib.Path(os.environ["RUNNER_TEMP"]) / FILE
    subprocess.run(["curl", "--fail", "--silent", "--show-error", "--location",
                    "--retry", "3", "--max-time", "90", "--output", str(tmp), URL], check=True)
    model = tmp.read_bytes()
    assert len(model) == BYTES and hashlib.sha256(model).hexdigest() == SHA
    note("Downloaded the exact pinned 2,357,952-byte FireRed model and verified SHA-256.")
    adb("install", "-r", "-g", "app/build/outputs/apk/debug/app-debug.apk")
    shell("pm", "clear", PKG)
    shell("pm", "grant", PKG, "android.permission.POST_NOTIFICATIONS")
    shell("mkdir", "-p", LOCAL)
    adb("push", str(tmp), STAGING)
    shell("run-as", PKG, "mkdir", "-p", "files/studio/models")
    shell("run-as", PKG, "cp", STAGING, "files/studio/models/" + FILE)
    verify_digest("files/studio/models/" + FILE, as_app=True)
    launch()
    backup_panel()
    look("FireRed speech detector")
    capture("01-verified-weight")
    tap("Save backup")
    choose_documents_folder()
    tap("Use this folder", "USE THIS FOLDER")
    tap("Allow", "ALLOW")
    verify_digest(SAVED)
    note("PASS: the real DocumentsUI folder picker backed up the exact pinned weight to user-owned Documents.")
    capture("02-backup-complete")

    shell("am", "force-stop", PKG)
    assert "Success" in shell("pm", "clear", PKG), "Could not clear test app's data"
    verify_digest(SAVED)
    shell("pm", "grant", PKG, "android.permission.POST_NOTIFICATIONS")
    launch()
    backup_panel()
    look("No supported models installed. Download a model or restore a backup to get started.")
    assert not present("FireRed speech detector", attempts=1), "Library unexpectedly survived app-data clear"
    capture("03-cleared-library")
    select_restore_file(FILE)
    verify_model_by_backing_up_again(1)
    capture("04-restored-weight")
    note("PASS: external backup survived clearing app data, and real Android SAF import restored the exact verified weight.")

    # A changed byte but unchanged length ensures this reaches the hash check (not just size checking).
    bad = tmp.with_name("fire-red-corrupted-qa.gguf")
    bad.write_bytes(model[:-1] + bytes([model[-1] ^ 1]))
    adb("push", str(bad), LOCAL + "/" + bad.name)
    backup_panel()
    select_restore_file(bad.name)
    tap("Queue")
    look("1 file(s) not restored. This backup failed model verification. The installed copy was not changed.")
    capture("05-corruption-rejected")
    verify_model_by_backing_up_again(2)
    note("PASS: a same-size corrupted file was rejected without altering the installed weight.")
except Exception as exc:
    note(f"FAIL: {exc}")
    try:
        capture("99-failed")
    except Exception:
        pass
    raise
finally:
    # Clear only the test package on the verified disposable CI emulator.
    shell("pm", "clear", PKG, check=False)
