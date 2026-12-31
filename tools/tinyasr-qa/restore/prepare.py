"""Only change two compressed pin pairs in a disposable build. No binaries or weights."""
from pathlib import Path
import hashlib
import shutil

def replace_once(text, src, dst):
    assert text.count(src) == 1, src
    return text.replace(src, dst, 1)

root = Path.cwd()
assert not (root / ".git").exists(), "never edit the checked-out app"
prefix = Path("app/src/main/java/com/studiosubtitle")
model = prefix / "StudioTinyAsrModels.kt"
body = model.read_text()
n = 262161
for literal, original_sha, salt in [
    ("38_764_152L", "a45ae9ceefd835f445129186d305162ee40a2c7603b2c8bd762e4a51cbb303d7", 11),
    ("1_936_861L", "4f4fd094f7d05a852d037c5c190c91fd2c0b87047f4f788da63ad7322e7fbc13", 79),
]:
    digest = hashlib.sha256(bytes((i * 17 + (i >> 8) + salt) & 255 for i in range(n))).hexdigest()
    body = replace_once(replace_once(body, literal, f"{n}L"), original_sha, digest)
    print("neutral fixture", n, digest)
model.write_text(body)
gradle = Path("app/build.gradle.kts")
with gradle.open("a") as f:
    f.write('\ndependencies { testImplementation("org.robolectric:robolectric:4.14.1") }\n')
testdir = Path("app/src/test/java/com/studiosubtitle")
shutil.copyfile("tools/tinyasr-qa/restore/RestoreTransactionHostTest.kt", testdir / "RestoreTransactionHostTest.kt")
