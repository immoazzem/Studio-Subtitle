"""Acquire a real prior JVM checkpoint and compete for its actual Linux POSIX writer lease."""
import hashlib
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest

from admission import Refused, reserve
from shapes import Asset, Prefix, View
sys.path.insert(0, str(Path(__file__).resolve().parents[1]/'model-pause-receipt-qa'))
import test_pause as prior


class LiveReceipt(unittest.TestCase):
    def test_live_prior_resume_excludes_admission_then_same_prefix_gets_one_slot(self):
        with tempfile.TemporaryDirectory() as tmp:
            root=Path(tmp)
            for name in ('owned','arb','legacy'):
                (root/name).mkdir(mode=0o700)
            group=root/'owned'/'speech.bin'
            group.mkdir(mode=0o700)
            origin=prior.Origin()
            try:
                def argv(op):
                    return ['java','-Xmx32m','-cp',prior.CLASSES,'PauseProbe',op,str(group),
                            origin.url,str(len(prior.BODY)),prior.PIN]
                def cli(op, text):
                    out=subprocess.run(argv(op),text=True,capture_output=True,timeout=prior.WAIT)
                    self.assertEqual((out.returncode,out.stdout.strip()),(0,text))
                live=prior.Live(argv('capture'))
                try:
                    live.until('STAGED 8193')
                    live.send('PAUSE');live.until('PAUSED 8193')
                    self.assertTrue(origin.closed.wait(prior.WAIT))
                finally:
                    live.kill()
                cli('inspect','PAUSED 8193')
                stages=list(group.glob('*.part'));self.assertEqual(len(stages),1)
                stage=stages[0];s=stage.lstat()
                a=Asset('speech.bin',origin.url,len(prior.BODY),prior.PIN)
                # The fixture's expected prefix is independent of the staged data; inspect validated its real receipt.
                owner=Prefix(a,stage.stem,(s.st_dev,s.st_ino),prior.N,hashlib.sha256(prior.BODY[:prior.N]).hexdigest())
                empty=lambda:View((),())
                before=(stage.read_bytes(),(group/'receipt').read_bytes())
                self.assertEqual(before[0],prior.BODY[:prior.N])
                # A real writer holds its Java FileChannel lease but has not yet received its suffix headers.
                origin.range_tag='"different"'
                origin.allow_range.clear()
                active=prior.Live(argv('resume'))
                try:
                    self.assertTrue(origin.range_seen.wait(prior.WAIT))
                    with self.assertRaisesRegex(Refused,'^BUSY$'):
                        reserve(root,owner,empty)
                    self.assertFalse((root/'arb'/'slot').exists())
                finally:
                    origin.allow_range.set()
                    try:
                        active.until('REFUSED VALIDATOR')
                    finally:
                        active.kill()
                self.assertEqual(origin.requests,[prior.FIRST,prior.RANGE])
                cli('inspect','PAUSED 8193')
                q=os.statvfs(root).f_frsize
                full=((len(prior.BODY)+q-1)//q)*q
                with self.assertRaisesRegex(Refused,'^SPACE$'):
                    reserve(root,owner,empty,cap=(32<<20)+full-1)
                r=reserve(root,owner,empty,cap=(32<<20)+full)
                self.assertEqual((0,full,(32<<20)+full),(r.legacy,r.candidate,r.needed))
                self.assertEqual(before,(stage.read_bytes(),(group/'receipt').read_bytes()))
                self.assertEqual(origin.requests,[prior.FIRST,prior.RANGE])
                print('real Java receipt 8193: live Java range lease excluded storage claim; stale range refused; '
                      'one durable slot after release, zero extra GETs and identical original receipt/stage',flush=True)
            finally:
                origin.close()


if __name__=='__main__':
    unittest.main(verbosity=2)
