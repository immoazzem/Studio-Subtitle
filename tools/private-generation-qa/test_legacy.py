#!/usr/bin/env python3
"""Actual Linux process-owned locks, stable descriptor read and independent readbacks."""
import os
import pathlib
import select
import subprocess
import sys
import tempfile
import unittest

from test_generation import test_root, host_probe
CLASSES=sys.argv[1]
PROBE=host_probe(CLASSES)
sys.argv=[sys.argv[0]]
JAVA=["java","-XX:-UsePerfData","-Dstudio.qa.creation.probe="+PROBE,"--add-opens=java.base/sun.nio.ch=ALL-UNNAMED","--add-opens=java.base/java.io=ALL-UNNAMED","-cp", CLASSES,"com.studiosubtitle.LegacyHost"]

def run(root,phase):
    p=subprocess.run(JAVA+[str(root),phase],check=True,capture_output=True,text=True,timeout=30)
    return p.stdout.strip()

class Legacy(unittest.TestCase):
    def setUp(self):
        self.tmp=test_root()
        self.root=pathlib.Path(self.tmp.name)/"synthetic-legacy"
        run(self.root,"seed")
        self.body=self.root/"legacy.bin"
        self.row=self.root/"legacy.receipt"
        self.original=self.body.read_bytes()
        self.receipt=self.row.read_bytes()
        self.before=self.body.stat()
    def tearDown(self): self.tmp.cleanup()
    def intact(self):
        self.assertEqual(self.original,self.body.read_bytes())
        self.assertEqual(self.receipt,self.row.read_bytes())
        a=self.body.stat()
        self.assertEqual((a.st_dev,a.st_ino,a.st_size,a.st_mtime_ns),(self.before.st_dev,self.before.st_ino,self.before.st_size,self.before.st_mtime_ns))
    def test_terminal_copy_readonly_and_capacity_boundary(self):
        self.assertRegex(run(self.root,"read"),r"^COPIED 24607 [a-f0-9]{64}$")
        self.assertEqual(run(self.root,"space"),"REFUSED")
        self.assertEqual(run(self.root,"exact-space"),"ADMITTED")
        self.intact()
    def test_migrate_bootstrap_and_cold_idempotent(self):
        self.assertEqual(run(self.root,"migrate"),"MIGRATED")
        target=self.root.parent/"private-copy"
        pointer=(target/"active").read_text()
        self.assertRegex(pointer,r"^PG-ACTIVE-1\n[0-9a-f-]{36} 24607 [a-f0-9]{64}\n$")
        generation=pointer.splitlines()[1].split()[0]
        obj=target/f"g-{generation}.bin"
        self.assertEqual(obj.read_bytes(),self.original)
        self.assertNotEqual(obj.stat().st_ino,self.before.st_ino)
        before={p.name:(p.stat().st_ino,p.read_bytes()) for p in target.iterdir()}
        self.assertEqual(run(self.root,"migrate"),"MIGRATED")
        self.assertEqual(before,{p.name:(p.stat().st_ino,p.read_bytes()) for p in target.iterdir()})
        self.intact()
    def test_active_other_process_then_terminal(self):
        p=subprocess.Popen(JAVA+[str(self.root),"active"],stdin=subprocess.PIPE,stdout=subprocess.PIPE,stderr=subprocess.PIPE)
        try:
            self.assertTrue(select.select([p.stdout],[],[],30)[0],"active writer failed to report")
            self.assertEqual(p.stdout.readline(),b"ACTIVE\n")
            self.assertEqual(run(self.root,"refuse"),"REFUSED")
            self.assertIn(b"ACTIVE",self.row.read_bytes())
            self.assertEqual(self.body.read_bytes(),self.original[:8193])
            with self.assertRaises(subprocess.CalledProcessError):run(self.root,"migrate")
            self.assertFalse((self.root.parent/"private-copy").exists())
            p.stdin.write(b"q");p.stdin.flush()
            self.assertEqual(p.wait(timeout=15),0,p.stderr.read())
            # The writer (not importer) created the terminal state. Rebase its mtime.
            self.assertEqual(self.before.st_ino,self.body.stat().st_ino)
            self.before=self.body.stat()
            self.assertRegex(run(self.root,"read"),r"^COPIED 24607 [a-f0-9]{64}$")
            self.intact()
        finally:
            if p.poll() is None:p.kill();p.wait(timeout=10)
            p.stdin.close();p.stdout.close();p.stderr.close()
    def test_active_receipt_after_writer_death_holds(self):
        p=subprocess.Popen(JAVA+[str(self.root),"active"],stdin=subprocess.PIPE,stdout=subprocess.PIPE,stderr=subprocess.PIPE)
        try:
            self.assertTrue(select.select([p.stdout],[],[],30)[0])
            self.assertEqual(p.stdout.readline(),b"ACTIVE\n")
            p.kill();p.wait(timeout=10)
            self.assertEqual(run(self.root,"refuse"),"REFUSED")
            self.assertEqual(self.original[:8193],self.body.read_bytes())
            self.assertIn(b"ACTIVE",self.row.read_bytes())
        finally:
            if p.poll() is None:p.kill();p.wait(timeout=10)
            p.stdin.close();p.stdout.close();p.stderr.close()
    def test_partial_source_holds(self):
        self.body.write_bytes(self.original[:-1])
        self.assertEqual(run(self.root,"refuse"),"REFUSED")
        self.assertEqual(self.body.read_bytes(),self.original[:-1])
        self.assertEqual(self.row.read_bytes(),self.receipt)
    def test_unknown_authority_holds(self):
        self.row.write_bytes(self.receipt.replace(b"12345678-1234",b"22345678-1234"))
        after=self.row.read_bytes()
        self.assertNotEqual(after,self.receipt)
        self.assertEqual(run(self.root,"refuse"),"REFUSED")
        self.assertEqual(self.row.read_bytes(),after)
        self.assertEqual(self.body.read_bytes(),self.original)
    def test_unknown_inventory_holds(self):
        (self.root/"extra.bin").write_bytes(b"unknown")
        self.assertEqual(run(self.root,"refuse"),"REFUSED")
        self.assertEqual((self.root/"extra.bin").read_bytes(),b"unknown")
        self.intact()
    def test_same_byte_source_replacement_precommit_holds(self):
        self.assertEqual(run(self.root,"copy-replacement"),"REPLACEMENT_REFUSED")
        self.assertEqual(self.original,self.body.read_bytes())
        self.assertNotEqual(self.before.st_ino,self.body.stat().st_ino)
        self.assertEqual(self.receipt,self.row.read_bytes())
    def test_same_byte_row_replacement_precommit_holds(self):
        before=self.row.stat()
        self.assertEqual(run(self.root,"copy-row-replacement"),"ROW_REPLACEMENT_REFUSED")
        self.assertEqual(self.receipt,self.row.read_bytes())
        self.assertNotEqual(before.st_ino,self.row.stat().st_ino)
        self.intact()
    def test_same_inode_postcopy_corruption_holds(self):
        self.assertEqual(run(self.root,"copy-corruption"),"CORRUPTION_REFUSED")
        self.assertEqual(self.before.st_ino,self.body.stat().st_ino)
        self.assertNotEqual(self.original,self.body.read_bytes())
        self.assertEqual(self.receipt,self.row.read_bytes())
    def test_same_size_wrong_pin_holds(self):
        wrong=bytes([self.original[0]^1])+self.original[1:]
        self.body.write_bytes(wrong)
        self.assertEqual(run(self.root,"refuse"),"REFUSED")
        self.assertEqual(self.body.read_bytes(),wrong)
        self.assertEqual(self.receipt,self.row.read_bytes())
    def test_multiple_links_hold(self):
        target=self.root.parent/"other.bin"
        os.link(self.body,target)
        self.assertEqual(run(self.root,"refuse"),"REFUSED")
        self.assertEqual(self.original,target.read_bytes())
        self.intact()
    def test_seed_does_not_adopt_existing_root(self):
        with self.assertRaises(subprocess.CalledProcessError):run(self.root,"seed")
        self.intact()
    def test_symlink_holds(self):
        target=self.root.parent/"outside.bin";target.write_bytes(self.body.read_bytes())
        self.body.unlink();self.body.symlink_to(target)
        self.assertEqual(run(self.root,"refuse"),"REFUSED")
        self.assertTrue(self.body.is_symlink())
        self.assertEqual(target.read_bytes(),self.original)
if __name__=="__main__": unittest.main(verbosity=2)
