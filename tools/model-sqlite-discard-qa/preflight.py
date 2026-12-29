"""Run real discard-overlay preparation in isolated staging dirs, never the tracked app."""
import os, shutil, subprocess, sys, tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
TOOLS = Path("tools/model-sqlite-discard-qa")
SCALE = Path("tools/model-sqlite-scale-qa")
INTERRUPT = Path("tools/model-sqlite-interrupt-qa")
JAVA = Path("app/src/androidTest/java/com/studiosubtitle")
DEBUG_JAVA = Path("app/src/debug/java/com/studiosubtitle")
SLOT = Path("app/src/main/java/com/studiosubtitle/ExclusiveTransferSlot.java")
BRANCH = "refs/heads/qa/model-sqlite-retry-discard"
INPUT = [
    SCALE/"prepare.py", Path("tools/model-sqlite-checkpoint-qa/SqlChunks.java"),
    Path("tools/model-resume-gate-qa/CheckpointGate.java"),
    *(SCALE/name for name in ("ResourceMeter.java", "ScaleSeed.java", "ScaleFile.java", "ScaleJourney.java")),
    INTERRUPT/"InterruptedJourney.java", INTERRUPT/"RetryFile.java", SLOT,
]
EXTRA = ("DiscardPlatform.java", "QaDiscard.java", "DiscardJourney.java", "slot-method.java.txt")
EXPECTED = {JAVA/name for name in (
    "CheckpointGate.java","ResourceMeter.java","ScaleSeed.java","ScaleFile.java","ScaleJourney.java",
    "InterruptedJourney.java", "RetryFile.java", "DiscardJourney.java")}
EXPECTED.update([DEBUG_JAVA/"ScaleChunks.java", DEBUG_JAVA/"QaDiscard.java", DEBUG_JAVA/"DiscardPlatform.java",
    Path("app/src/debug/AndroidManifest.xml"), Path("app/src/debug/res/xml/qa_scale_loopback.xml")])

def files(stage):
    return {p.relative_to(stage): p.read_bytes() for p in (stage/"app").rglob("*") if p.is_file()}

def check(flag, ref, want, optimized=False, corrupt=False, collision=False):
    with tempfile.TemporaryDirectory() as temp:
        stage = Path(temp)
        (stage/JAVA).mkdir(parents=True)
        for src in INPUT:
            (stage/src).parent.mkdir(parents=True, exist_ok=True)
            shutil.copyfile(ROOT/src, stage/src)
        (stage/TOOLS).mkdir(parents=True, exist_ok=True)
        # Exercise exactly the actual Java and injection text consumed by the CI overlay.
        for name in EXTRA:
            shutil.copyfile(ROOT/TOOLS/name, stage/TOOLS/name)
        if corrupt:
            (stage/SLOT).write_bytes((stage/SLOT).read_bytes()+b"\n")
        if collision:
            (stage/JAVA/"DiscardJourney.java").write_text("preexisting")
        prior = files(stage)
        env = dict(os.environ, GITHUB_ACTIONS=flag, GITHUB_REF=ref)
        env.pop("PYTHONOPTIMIZE", None)
        cmd = [sys.executable] + (["-O"] if optimized else []) + ["-B", str(ROOT/TOOLS/"prepare.py")]
        p = subprocess.run(cmd, env=env, cwd=stage, capture_output=True, text=True, timeout=15)
        after = files(stage)
        if want:
            assert p.returncode == 0, p.stderr
            assert set(after) == set(prior) | EXPECTED, set(after) ^ (set(prior) | EXPECTED)
            marker = b"    /** No caller-supplied verifier"
            method = (stage/TOOLS/"slot-method.java.txt").read_bytes()
            original = prior[SLOT]
            assert original.count(marker) == 1
            expected = original.replace(marker, method+marker, 1)
            assert after[SLOT] == expected
            assert after[DEBUG_JAVA/"DiscardPlatform.java"] == (stage/TOOLS/"DiscardPlatform.java").read_bytes()
            assert after[DEBUG_JAVA/"QaDiscard.java"] == (stage/TOOLS/"QaDiscard.java").read_bytes()
            assert after[JAVA/"DiscardJourney.java"] == (stage/TOOLS/"DiscardJourney.java").read_bytes()
        else:
            assert p.returncode != 0, (flag, ref, optimized, corrupt, collision)
            assert prior == after, (flag,ref, set(after) ^ set(prior))
            assert "discard overlay refused" in p.stderr, p.stderr

def main():
    for flag, ref in (("true", "refs/heads/main"), ("true", BRANCH+"-other"),
                      ("true", "refs/tags/"+BRANCH.removeprefix("refs/heads/")),
                      ("false", BRANCH), ("", BRANCH),
                      ("true", "refs/heads/qa/model-sqlite-retry-transport")):
        check(flag, ref, False)
    check("true", BRANCH, False, optimized=True)
    check("true", BRANCH, False, corrupt=True)
    check("true", BRANCH, False, collision=True)
    check("true", BRANCH, True)
    print("10/10 discard preparer cases; exact insert, eight inherited overlay files, new QA inputs and zero changes on all nine rejected stages.")
if __name__ == "__main__":
    main()
