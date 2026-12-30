"""Real read-only binary, arbitrary held-stage bytes, exact open nodes, independent host decoder."""
import errno
import os
from pathlib import Path
import secrets
import subprocess
import tempfile
import unittest
import uuid

Q=Path(__file__).resolve().parent
W=".qa-volume-witness-v1"
N="qa-retirement-provider.bin"
TOTAL=4*1024*1024

class Stage(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.b=tempfile.TemporaryDirectory();cls.exe=Path(cls.b.name)/"probe"
        subprocess.run(["cc","-std=c11","-O2","-Wall","-Wextra","-Werror","-DQA_VOLUME_HOST_CONTROL",str(Q/"volume_probe.c"),"-o",str(cls.exe)],check=True)
    @classmethod
    def tearDownClass(cls):cls.b.cleanup()
    def setUp(self):
        t=tempfile.TemporaryDirectory();self.addCleanup(t.cleanup);self.d=Path(t.name)
        self.original=secrets.token_bytes(48);(self.d/W).write_bytes(self.original)
        self.token=str(uuid.uuid4());self.stage=self.d/(N+"."+self.token+".part")
        self.final=self.d/N
    def runprobe(self,mode,tok=None,ok=True):
        args=[str(self.exe),str(self.d),mode]+([self.token if tok is None else tok] if mode!="quiet" else [])
        r=subprocess.run(args,capture_output=True,text=True,timeout=4)
        if ok:self.assertEqual(0,r.returncode,(r.stdout,r.stderr))
        else:self.assertNotEqual(0,r.returncode,(r.stdout,r.stderr))
        return r.stdout.strip().splitlines()
    def test_positive_quiet_with_known_parent_marker_and_empty_stage(self):
        raw=self.runprobe("quiet");self.assertEqual("TREE quiet EMPTY",raw[1])
        self.assertEqual(self.original.hex(),raw[0].split()[-1])
    def test_only_exact_restore_prefix_is_a_restore_stage(self):
        (self.d/".studio-model-restoreX.partial").write_bytes(b"ordinary")
        self.assertEqual("TREE quiet EMPTY",self.runprobe("quiet")[1])
    def test_every_unknown_provider_or_restore_stage_blocks(self):
        for name in ("other.PaRt",".studio-model-restore-other.partial",N+".stray",N):
            with self.subTest(name=name):
                f=self.d/name;f.write_bytes(b"");self.runprobe("quiet",ok=False);f.unlink()
    def test_positive_full_read_not_file_size_or_guessed_prefix(self):
        hard=5131;prefix=b"R"*hard;self.stage.write_bytes(prefix+b"\x00"*(TOTAL-hard))
        row=self.runprobe("stage")[1].split()
        self.assertEqual(["TREE","stage"],row[:2])
        self.assertEqual([self.stage.stat().st_dev,self.stage.stat().st_ino,TOTAL],list(map(int,row[2:5])))
        self.assertEqual(f"{hard}:52,{TOTAL-hard}:00",row[5])
        with self.stage.open("r+b") as f:f.seek(TOTAL-3);f.write(b"ACB")
        self.assertTrue(self.runprobe("stage")[1].endswith(",1:41,1:43,1:42"))
    def test_wrong_token_overlap_symlink_missing_dir_fail_closed(self):
        self.stage.write_bytes(b"R"*8192)
        self.runprobe("stage",str(uuid.uuid4()),False)
        self.runprobe("stage","../../other",False)
        self.final.write_bytes(b"R"*4096);self.runprobe("stage",ok=False);self.final.unlink()
        self.stage.unlink();self.stage.symlink_to(self.d/W);self.runprobe("stage",ok=False)
        (self.d/W).unlink();self.runprobe("quiet",ok=False)
    def test_renamed_stage_and_same_size_replacement_distinguished(self):
        self.stage.write_bytes(b"R"*TOTAL)
        a=self.runprobe("stage")[1].split()
        self.stage.rename(self.final);b=self.runprobe("final")[1].split()
        self.assertEqual(a[2:],b[2:]);self.assertEqual("4194304:52",b[5])
        replacement=self.d/"replacement";replacement.write_bytes(b"R"*TOTAL);replacement.replace(self.final)
        c=self.runprobe("final")[1].split();self.assertNotEqual(b[3],c[3]);self.assertEqual(c[5],b[5])
    def test_excessive_nonuniform_data_not_accepted_as_a_short_report(self):
        self.stage.write_bytes(bytes(range(200))*100);self.runprobe("stage",ok=False)
    def test_absence_of_final_is_not_evidence_of_stage(self):
        self.runprobe("stage",ok=False);self.runprobe("final",ok=False)
    def test_wrong_scope_and_overlong_extent_fail(self):
        self.stage.write_bytes(b"R"*(TOTAL+1));self.runprobe("stage",ok=False)
        self.stage.unlink();self.runprobe("bad",ok=False)

if __name__=="__main__":unittest.main(verbosity=2)
