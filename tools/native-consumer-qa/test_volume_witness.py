#!/usr/bin/env python3
"""Exercise the same read-only POSIX binary as Android, using a disposable host directory."""
import errno
import os
from pathlib import Path
import secrets
import subprocess
import tempfile
import unittest

Q=Path(__file__).resolve().parent
NAME=".qa-volume-witness-v1"
ABSENT=".qa-volume-absent-control-v1"

class VolumeProbe(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.build=tempfile.TemporaryDirectory()
        cls.exe=Path(cls.build.name)/"probe"
        subprocess.run(["cc","-std=c11","-O2","-Wall","-Wextra","-Werror","-DQA_VOLUME_HOST_CONTROL",
                        str(Q/"volume_probe.c"),"-o",str(cls.exe)],check=True)
    @classmethod
    def tearDownClass(cls):cls.build.cleanup()
    def setUp(self):
        self.scratch=tempfile.TemporaryDirectory()
        self.addCleanup(self.scratch.cleanup)
        self.d=Path(self.scratch.name)
        self.body=secrets.token_bytes(48)
        (self.d/NAME).write_bytes(self.body)
    def probe(self,p=None):
        return subprocess.run([str(self.exe),str(self.d if p is None else p)],capture_output=True,text=True,timeout=3)
    def error(self,r,op,n):
        self.assertEqual(41,r.returncode,(r.stdout,r.stderr))
        self.assertEqual(b"",r.stderr.encode())
        words=r.stdout.strip().split()
        self.assertEqual(["ERR",op,str(n)],words[:3],words)
        self.assertEqual(5,len(words))
    def test_positive_requires_original_bytes_matching_opened_directory_and_file(self):
        r=self.probe();self.assertEqual(0,r.returncode,r.stdout+r.stderr)
        w=r.stdout.strip().split()
        self.assertEqual("OK",w[0]);self.assertNotEqual(os.getpid(),int(w[1]))
        self.assertEqual(os.getuid(),int(w[2]))
        st=self.d.stat();f=(self.d/NAME).stat()
        self.assertEqual([st.st_dev,st.st_ino,f.st_dev,f.st_ino,48,errno.ENOENT],list(map(int,w[3:9])))
        self.assertEqual(self.body,bytes.fromhex(w[9]))
    def test_missing_directory_is_not_missing_witness(self):
        self.error(self.probe(self.d/"wrong"),"open-dir",errno.ENOENT)
        (self.d/NAME).unlink()
        self.error(self.probe(),"open-witness",errno.ENOENT)
    def test_non_directory_and_symlink_are_not_absent(self):
        self.error(self.probe(self.d/NAME),"open-dir",errno.ENOTDIR)
        (self.d/NAME).rename(self.d/"other");(self.d/NAME).symlink_to(self.d/"other")
        self.error(self.probe(),"open-witness",errno.ELOOP)
    def test_permission_denied_is_not_absence(self):
        self.assertNotEqual(0,os.geteuid(),"run the probe controls as an ordinary user")
        self.d.chmod(0)
        try:self.error(self.probe(),"open-dir",errno.EACCES)
        finally:self.d.chmod(0o700)
    def test_unexpected_negative_control_and_malformed_extent_fail_closed(self):
        (self.d/ABSENT).write_bytes(b"x")
        r=self.probe();self.assertEqual(42,r.returncode,r.stdout);self.assertIn("INVALID negative-exists",r.stdout)
        (self.d/ABSENT).unlink();(self.d/NAME).write_bytes(self.body+b"x")
        r=self.probe();self.assertEqual(42,r.returncode,r.stdout);self.assertIn("INVALID file-shape",r.stdout)

if __name__=="__main__":unittest.main(verbosity=2)
