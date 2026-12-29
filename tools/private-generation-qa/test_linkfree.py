"""Independent link-free retirement acceptance on tiny generated files; no Android assumptions."""
import hashlib,os,stat,subprocess,unittest
from test_generation import JOB,OLD,BODY
from test_active_reader import ActiveReaderTest

class LinkFreeControls(ActiveReaderTest):
    def settled(self):
        self.runop("base");self.runop("publish");self.runop("settle")
        return self.store/"retire.ready"
    def test_ready_single_link_and_separate_immutable_issuance(self):
        ready=self.settled()
        self.assertEqual(ready.stat().st_nlink,1,"metadata must never require hardlink")
        self.assertFalse((self.store/"retire.witness").exists())
        self.assertEqual(stat.S_IMODE(ready.stat().st_mode),0o400)
        issuance=(self.store/"retire.issuance").read_text().splitlines()
        self.assertEqual(issuance[0],"PG-ISSUANCE-2")
        self.assertEqual(issuance[1],JOB)
        self.assertEqual(len(issuance),7)
        self.assertEqual(len(issuance[3].split()),7)
        self.assertEqual(len(issuance[4].split()),4)
        self.assertEqual(len(issuance[5].split()),7)
        self.assertRegex(issuance[6],r"^[a-f0-9]{64}$")
        self.assertEqual(issuance[5].split()[:2],[str(ready.stat().st_dev),str(ready.stat().st_ino)])
        self.assertEqual(len((self.store/"base.creation").read_text().splitlines()),6)
        snap=self.snap();self.runop("retire");final=self.snap()
        self.assertEqual(final["retired"],snap["retire.ready"])
        self.assertEqual(final["retire.issuance"],snap["retire.issuance"])
    def test_external_owner_and_terminal_exact_copy_substitution_refused(self):
        ready=self.settled()
        for fixed in ("external.owner","terminal.proof"):
            p=self.root/fixed;orig=self.root/(fixed+".saved");original=p.read_bytes()
            p.rename(orig);p.write_bytes(original)
            before=self.snap();self.runop("retire",hold=True);self.assertEqual(self.snap(),before)
            p.unlink();orig.rename(p)
        self.runop("retire");self.assertFalse(ready.exists())
    def test_missing_qualified_witness_refuses_before_cleanup(self):
        self.settled();before=self.snap()
        for operation in ("read","publish","retire"):
            self.runop(operation,mode="unqualified",hold=True);self.assertEqual(self.snap(),before)
    def test_registered_receipt_requires_generation_and_birth_even_when_same_inode(self):
        self.settled();before=self.snap()
        for mode in ("generation-unavailable","generation-changed","birth-changed"):
            self.runop("retire",mode=mode,hold=True);self.assertEqual(self.snap(),before)
    def test_prior_unpaired_stage_never_converted(self):
        self.runop("base")
        # Old-format complete bytes and plausible legacy metadata are still unregistered.
        old=self.store/"base.creation";old.chmod(0o600)
        old.write_text("\n".join(old.read_text().splitlines()[:5])+"\n")
        old.chmod(0o400);before=self.snap()
        for op in ("read","publish","retire"):
            self.runop(op,hold=True);self.assertEqual(self.snap(),before)
    def test_ordinary_receipt_refresh_rejects_recycled_or_changed_identity(self):
        r=self.settled();old=r.stat();raw=r.read_bytes()
        r.unlink();r.write_bytes(raw);r.chmod(0o400)
        # Equal payload and matching mtime are not the original qualified witness.
        os.utime(r,ns=(old.st_atime_ns,old.st_mtime_ns),follow_symlinks=False)
        print("ORDINARY METADATA REFRESH same inode",old.st_ino==r.stat().st_ino,flush=True)
        before=self.snap()
        for op in ("read","retire"):
            self.runop(op,hold=True);self.assertEqual(self.snap(),before)

if __name__=="__main__":
    names=[x for x in unittest.defaultTestLoader.getTestCaseNames(LinkFreeControls) if x in LinkFreeControls.__dict__]
    import sys
    if len(sys.argv)>1:names=[x for x in names if x in sys.argv[1:]]
    outcome=unittest.TextTestRunner(verbosity=2).run(unittest.TestSuite(LinkFreeControls(n) for n in names))
    raise SystemExit(0 if outcome.wasSuccessful() else 1)
