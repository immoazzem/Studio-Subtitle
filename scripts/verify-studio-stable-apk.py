"""Fail closed if a candidate APK cannot update the stable Studio installation."""
import os
import pathlib
import re
import subprocess
import sys

apk, build_tools = map(pathlib.Path, sys.argv[1:])
expected = re.sub(r"[:\s]", "", os.environ.get("STUDIO_RELEASE_CERT_SHA256", "")).lower()
if not re.fullmatch("[0-9a-f]{64}", expected):
    raise SystemExit("Set STUDIO_RELEASE_CERT_SHA256 to the stable certificate SHA-256 digest.")
previous = os.environ.get("STUDIO_RELEASE_LAST_VERSION_CODE", "")
if not re.fullmatch("[0-9]{1,10}", previous):
    raise SystemExit("Set STUDIO_RELEASE_LAST_VERSION_CODE to the highest previously distributed versionCode.")
signed = subprocess.check_output(
    [build_tools / "apksigner", "verify", "--min-sdk-version", "28", "--verbose", "--print-certs", apk],
    text=True,
)
signers = re.findall(r"^Signer #\d+ certificate SHA-256 digest: ([0-9a-fA-F]+)$", signed, re.M)
if [digest.lower() for digest in signers] != [expected]:
    raise SystemExit("The APK must have exactly the configured stable signing certificate.")
if not re.search(r"^Verified using v[23] scheme.*: true$", signed, re.M):
    raise SystemExit("The APK must verify using Android v2 or v3 APK signing.")
badging = subprocess.check_output([build_tools / "aapt", "dump", "badging", apk], text=True)
identity = re.search(r"^package: name='([^']+)' versionCode='(\d+)' versionName='([^']+)'", badging, re.M)
if not identity or identity[1] != "com.studiosubtitle":
    raise SystemExit("The APK application ID does not match Studio Subtitle.")
if not re.fullmatch(r"\d+\.\d+\.\d+", identity[3]) or "application-debuggable" in badging:
    raise SystemExit("The stable artifact must be a non-debuggable release with a numeric release version.")
if int(identity[2]) <= int(previous):
    raise SystemExit("Bump versionCode above the last distributed Studio Subtitle build.")
print(f"Verified Studio Subtitle {identity[3]} (versionCode {identity[2]}) with the expected stable signer.")
