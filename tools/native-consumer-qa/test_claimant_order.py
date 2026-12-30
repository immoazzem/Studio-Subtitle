"""Independent Linux lock oracle around deterministic original/ordered terminal checks."""
import ctypes
import errno
import fcntl
import os
import select
import stat
import subprocess
import sys
import tempfile
import unittest
import uuid
from pathlib import Path

Q = Path(__file__).resolve().parent
ROOT = Q.parents[1]
sys.path.insert(0, str(ROOT / "tools/rolling-ownership-qa"))
from test_banks import compiler


class Flock(ctypes.Structure):
    # Linux LP64 native struct flock (host only).
    _fields_ = [("type", ctypes.c_short), ("whence", ctypes.c_short),
                ("start", ctypes.c_long), ("length", ctypes.c_long),
                ("pid", ctypes.c_int)]


def inspect_lock(path, identity, holder=None):
    """Actual F_SETLK + independent kernel owner, only on original fixture inode."""
    fd = os.open(path, os.O_RDWR | os.O_CLOEXEC | os.O_NOFOLLOW | os.O_NONBLOCK)
    try:
        st = os.fstat(fd)
        assert (st.st_dev, st.st_ino) == identity
        assert stat.S_ISREG(st.st_mode) and stat.S_IMODE(st.st_mode) == 0o600
        assert st.st_nlink == 1 and st.st_uid == os.getuid() and st.st_size == 0
        try:
            fcntl.lockf(fd, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except OSError as exc:
            assert exc.errno in (errno.EACCES, errno.EAGAIN), exc
            assert holder is not None, "kernel lock still held at cleanup"
            q = Flock(fcntl.F_WRLCK, os.SEEK_SET, 0, 0, 0)
            answer = Flock.from_buffer_copy(fcntl.fcntl(fd, fcntl.F_GETLK, bytes(q)))
            assert (answer.type, answer.whence, answer.start, answer.length, answer.pid) == (
                fcntl.F_WRLCK, os.SEEK_SET, 0, 0, holder), "wrong kernel lock claimant"
        else:
            fcntl.lockf(fd, fcntl.LOCK_UN)
            assert holder is None, "same-generation guard did not hold the kernel lock"
        assert (path.stat().st_dev, path.stat().st_ino) == identity
    finally:
        os.close(fd)


def snapshot(root):
    files = {}
    for path in root.rglob("*"):
        st = path.lstat()
        if stat.S_ISREG(st.st_mode):
            files[str(path.relative_to(root))] = (
                st.st_dev, st.st_ino, st.st_mode, st.st_size, st.st_mtime_ns,
                st.st_ctime_ns, st.st_nlink, path.read_bytes(),
            )
        else:
            assert stat.S_ISDIR(st.st_mode)
    return files


class ClaimantOrder(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.classes = tempfile.TemporaryDirectory()
        cls.addClassCleanup(cls.classes.cleanup)
        main = ROOT / "app/src/main/java/com/studiosubtitle"
        subprocess.run([*compiler(), "-source", "17", "-target", "17", "-Xlint:all,-options,-try,-serial",
                        "-Werror", "-d", cls.classes.name,
                        str(main / "BoundModelJob.java"), str(main / "ExclusiveTransferSlot.java"),
                        str(Q / "ClaimantOrderHost.java")], check=True)

    def exercise(self, mode):
        with tempfile.TemporaryDirectory() as dest:
            root = Path(dest)
            p = subprocess.Popen(["java", "-XX:-UsePerfData", "-cp", self.classes.name,
                                  "com.studiosubtitle.ClaimantOrderHost", dest, mode],
                                 stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                                 stderr=subprocess.PIPE, text=True)
            phases = [("NATIVE_HELD", True), ("NATIVE_REFUSED", True)]
            if mode == "contention":
                phases += [("NATIVE_RELEASED", False), ("READINESS_HELD", True),
                           ("ORIGINAL_RED", True), ("READINESS_RELEASED", False),
                           ("CORRECTED_GREEN", False)]
            else:
                phases += [("NATIVE_STILL_HELD", True), ("NEGATIVE_RELEASED", False)]
            seen = {}
            generation = lock = identity = original = None
            try:
                for phase, held in phases:
                    self.assertTrue(select.select([p.stdout], [], [], 10)[0], phase)
                    line = p.stdout.readline().strip()
                    facts = line.split()
                    self.assertEqual(len(facts), 3, line)
                    name, thread, job = facts
                    self.assertEqual(name, phase)
                    self.assertTrue(thread.isdecimal() and int(thread) > 0)
                    self.assertEqual(str(uuid.UUID(job)), job)
                    if generation is None:
                        generation = job
                        lock = root / ("studio-model-job-" + job) / "writer.lock"
                        st = lock.stat()
                        identity = (st.st_dev, st.st_ino)
                        original = snapshot(root)
                    self.assertEqual(job, generation)
                    self.assertNotEqual(os.getpid(), p.pid)
                    inspect_lock(lock, identity, p.pid if held else None)
                    self.assertEqual(snapshot(root), original, "owner or terminal fixture changed")
                    seen[name] = thread
                    print("HOST_CLAIMANT", phase, "job", job, "thread", thread,
                          "java_pid", p.pid, "probe_pid", os.getpid(),
                          "dev_ino", identity, "kernel", "BUSY" if held else "FREE", flush=True)
                    p.stdin.write(name + "\n"); p.stdin.flush()
                out, err = p.communicate(timeout=10)
                self.assertEqual((p.returncode, out, err), (0, "", ""))
                self.assertNotEqual(seen["NATIVE_HELD"], seen["NATIVE_REFUSED"])
                if mode == "contention":
                    self.assertEqual(seen["NATIVE_HELD"], seen["NATIVE_RELEASED"])
                    self.assertEqual(seen["READINESS_HELD"], seen["READINESS_RELEASED"])
                    self.assertEqual(seen["NATIVE_REFUSED"], seen["ORIGINAL_RED"])
                    self.assertEqual(seen["ORIGINAL_RED"], seen["CORRECTED_GREEN"])
                    self.assertEqual(len({seen["NATIVE_HELD"], seen["READINESS_HELD"],
                                          seen["ORIGINAL_RED"]}), 3)
                else:
                    self.assertEqual(seen["NATIVE_HELD"], seen["NATIVE_STILL_HELD"])
                    self.assertNotIn("CORRECTED_GREEN", seen)
            finally:
                if p.poll() is None:
                    p.kill()
                    p.communicate(timeout=10)

    def test_original_red_then_single_ordered_green(self):
        self.exercise("contention")

    def test_unreleased_native_refuses_readiness_and_terminal(self):
        self.exercise("unreleased-native")

    def test_probe_rejects_different_lock_inode(self):
        with tempfile.TemporaryDirectory() as dest:
            original, other = Path(dest) / "original", Path(dest) / "other"
            for path in (original, other):
                path.touch(mode=0o600)
            st = original.stat()
            with self.assertRaises(AssertionError):
                inspect_lock(other, (st.st_dev, st.st_ino))


if __name__ == "__main__":
    unittest.main(verbosity=2)
