"""Read-only capability survey for dedicated standard runners; never boots or installs Android.
No credentials, device identifiers, model assets, guest images, or instance registration.
A positive result is a candidate for an actual test, not evidence of inference.
"""
import fcntl
import json
import os
import pathlib
import platform
import shutil
import subprocess

MiB = 1 << 20
system, arch = platform.system(), platform.machine()
arm = arch.lower() in ("aarch64", "arm64")
sdk = pathlib.Path(os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT") or
                   (str(pathlib.Path.home() / "Library/Android/sdk") if system == "Darwin" else "/usr/local/lib/android/sdk"))
emulator = sdk / "emulator/emulator"
image = sdk / "system-images/android-35/google_apis/arm64-v8a"
def query(args, timeout=20):
    try:
        p = subprocess.run(args, capture_output=True, text=True, timeout=timeout, check=False)
        return p.returncode, p.stdout.strip()
    except (OSError, subprocess.TimeoutExpired):
        return None, ""

accelerator = "unverified"
if system == "Linux":
    if not os.path.exists("/dev/kvm"):
        accelerator = "no-kvm-device"
    else:
        try:
            with open("/dev/kvm", "rb+", buffering=0) as kvm:
                # KVM_GET_API_VERSION followed by KVM_CREATE_VM (no vCPU or guest memory).
                if fcntl.ioctl(kvm, 0xAE00, 0) == 12:
                    vm = fcntl.ioctl(kvm, 0xAE01, 0)
                    os.close(vm)
                    accelerator = "kvm-empty-vm-ok"
        except OSError:
            accelerator = "kvm-unusable"
elif system == "Darwin":
    rc, value = query(["sysctl", "-n", "kern.hv_support"])
    accelerator = { "0": "host-reports-no-hvf", "1": "host-reports-hvf" }.get(value, "unknown-hvf")
    rc, supported = query(["swift","-e","import Virtualization; print(VZVirtualMachine.isSupported)"], 60)
    if rc == 0 and supported in ("true","false"):
        accelerator += "/virtualization-" + supported

has_emulator = emulator.is_file() and os.access(emulator, os.X_OK)
accel_rc, accel_info = query([str(emulator), "-accel-check"]) if has_emulator else (None, "")
# emulator -accel-check reports its result code on the first numeric line; an outer
# zero exit by itself is not proof that the accelerator can be used.
accel_report = next((int(x.strip()) for x in accel_info.splitlines() if x.strip().isdigit()), None)
has_image = (image / "system.img").is_file() and (image / "package.xml").is_file()
disk = shutil.disk_usage(os.environ.get("RUNNER_TEMP", ".")).free // MiB
try:
    ram = os.sysconf("SC_PAGE_SIZE") * os.sysconf("SC_PHYS_PAGES") // MiB
except (ValueError,OSError):
    rc, mem = query(["sysctl","-n","hw.memsize"])
    ram = int(mem) // MiB if rc == 0 and mem.isdecimal() else None
summary = {
    "host_os": system, "host_arch": arch, "ram_mib": ram, "free_disk_mib": disk,
    "sdk_directory": sdk.is_dir(), "sdkmanager_installed": any(sdk.glob("cmdline-tools/*/bin/sdkmanager")),
    "emulator_installed": has_emulator, "emulator_accel_exit": accel_rc, "emulator_accel_report": accel_report,
    "api35_google_apis_arm64_image_installed": has_image, "host_acceleration": accelerator,
    "adb_installed": (sdk / "platform-tools/adb").is_file() or shutil.which("adb") is not None,
}
# This branch is only inventory. Definite no-go beats 'missing image'; do not attempt
# downloads here. A remotely available catalog entry isn't an installed system image.
no_acc = (system == "Linux" and accelerator != "kvm-empty-vm-ok") or (
    system == "Darwin" and ("host-reports-no-hvf" in accelerator or "/virtualization-false" in accelerator))
if not arm:
    status = "not-a-native-arm64-host"
elif no_acc:
    status = "blocked-no-usable-nested-accelerator"
elif not has_emulator or accel_report != 0 or accel_rc != 0 or not has_image:
    status = "not-ready-sdk-or-acceleration-unverified"
elif ram is None or ram < 6000 or disk < 4096:
    status = "not-ready-resource-envelope"
else:
    status = "candidate-only-needs-real-guest-abi-and-inference"
summary["status"] = status
print(json.dumps(summary, indent=2, sort_keys=True))
if "GITHUB_STEP_SUMMARY" in os.environ:
    with open(os.environ["GITHUB_STEP_SUMMARY"], "a", encoding="utf-8") as fh:
        fh.write("**Read-only ARM64 Android runner preflight (no inference).**\n\n")
        for k, v in summary.items():
            fh.write(f"- {k}: {v}\n")
