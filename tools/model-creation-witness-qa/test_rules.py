#!/usr/bin/env python3
"""Independent expectations for the read-only creation-evidence comparator."""
import ctypes as C, os, sys, tempfile, unittest
from pathlib import Path
L = C.CDLL(sys.argv.pop(1))
Row = C.c_int64 * 14
L.cw_compare.argtypes = [C.POINTER(C.c_int64), C.POINTER(C.c_int64), C.c_int]
L.cw_snapshot.argtypes = [C.c_int, C.POINTER(C.c_int64)]
def data():
    # stat errno, dev, ino, nlink, mode, uid, gen errno, uint32 gen;
    # statx errno, result mask, birth sec, ns, statx ino, FS magic.
    return Row(0,23,97,1,0o100600,10001,0,0x83225678,0,0xFFF,1720000000,123456789,97,0xef53)
class Rules(unittest.TestCase):
    def test_same_known_lifecycle(self): self.assertEqual(L.cw_compare(data(),data(),1),1)
    def test_identical_opaque_tuple_is_ambiguous_without_continuity(self): self.assertEqual(L.cw_compare(data(),data(),0),0)
    def test_replacement_separated_by_generation_even_when_all_other_evidence_matches(self):
        b=data(); b[7]+=1; self.assertEqual(L.cw_compare(data(),b,0),2)
    def test_replacement_separated_by_birth_even_with_equal_generation(self):
        b=data(); b[11]+=1; self.assertEqual(L.cw_compare(data(),b,0),2)
    def test_new_inode_is_not_continuity(self):
        b=data(); b[2]=b[12]=98; self.assertEqual(L.cw_compare(data(),b,1),2)
    def test_different_device_except_otherwise_equal(self):
        b=data(); b[1]+=1; self.assertEqual(L.cw_compare(data(),b,1),2)
    def test_metadata_failures_never_downgrade(self):
        for field,value in ((0,9),(1,0),(2,0),(3,0),(3,2),(4,0o040700),(5,-1),(6,25),(7,0),(7,-1),(7,0x100000000),(8,38),(9,0x7ff),(9,0x83f),(10,0),(11,0),(11,-1),(11,1000000000),(12,98),(13,0)):
            b=data(); b[field]=value
            with self.subTest(field=field,value=value):
                self.assertEqual(L.cw_compare(data(),b,1),0)
                self.assertEqual(L.cw_compare(b,data(),1),0)
    def test_invalid_fd_unusable(self):
        b=Row(); L.cw_snapshot(-1,b); self.assertNotEqual(b[0],0); self.assertEqual(L.cw_compare(b,b,1),0)
    def test_regular_fd_and_directory(self):
        with tempfile.TemporaryDirectory() as root:
            path=Path(root)/'body'; path.write_bytes(b'fixture body')
            with path.open('rb') as f:
                a=Row(); L.cw_snapshot(f.fileno(),a); s=os.fstat(f.fileno())
                self.assertEqual((a[0],a[1],a[2],a[3],a[5]),(0,s.st_dev,s.st_ino,1,s.st_uid))
            fd=os.open(root,os.O_RDONLY|os.O_DIRECTORY)
            try:
                b=Row(); L.cw_snapshot(fd,b); self.assertEqual(L.cw_compare(b,b,1),0)
            finally: os.close(fd)
if __name__=='__main__': unittest.main(verbosity=2)
