"""Independent process/physical bank assertions for explicit retry authority.

Only generated files in disposable QA roots. No real catalog, network, or user data.
"""
import hashlib
import subprocess
import struct
import unittest
import test_banks as base


class Intents(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        base.Banks.setUpClass()
        cls.addClassCleanup(base.Banks.tearDownClass)
        cls.classes,cls.probe=base.Banks.classes,base.Banks.probe
        subprocess.run([*base.compiler(),"-source","17","-target","17","-Xlint:all,-options,-try","-Werror",
                        "-cp",cls.classes.name,"-d",cls.classes.name,str(base.HERE/"IntentCli.java")],check=True)

    setUp=base.Banks.setUp
    originals=base.Banks.originals
    call=base.Banks.call
    blocked=base.Banks.blocked
    stable=base.Banks.stable
    held=base.Banks.held

    def cmd(self,op,*args):
        argv=base.Banks.cmd(self,op,*args)
        if op in ("begin-terminal","retry-terminal","pending"):argv[4]="com.studiosubtitle.IntentCli"
        return argv

    def start(self):
        t=self.call("fresh");t=self.call("next",t,1);t=self.call("next",t,2)
        self.current=t
        self.before=self.stable()
        self.ids={x.name:x.stat().st_ino for x in self.d.iterdir()}
        self.assertEqual(set(self.ids),{"bank0","bank1","page0","page1","readers","intent","permit"})
        return t

    def kill(self,op,t,phase):
        p=self.blocked(op,t,phase)
        p.kill();self.assertEqual(p.wait(5),-9)

    def active_unchanged(self):
        for name in ("bank0","page0","readers"):
            self.assertEqual(base.snap(self.d/name),self.before[0][name],name)
        self.assertEqual(base.snap(self.seal),self.before[1]);self.assertEqual(self.originals(),self.fixed)

    def pending(self):
        s=self.stable()
        t=self.call("pending")
        self.assertRegex(t,r"^[0-9a-f]{64}$")
        self.assertEqual(s,self.stable(),"pending inspection wrote to disk")
        self.assertNotEqual(t,self.current)
        for n in ("intent","permit"):
            self.assertIn((self.d/n).stat().st_size,range(1,513))
        return t

    def verify_issued_bytes(self,t):
        # A second parser, independent of Java parser and returned ticket. It verifies
        # exact parent/page/body identity, the real original terminal file's own qualified
        # witnesses, pin, and the permit's physical change stamp. No file is modified.
        h=lambda b:hashlib.sha256(b).digest()
        he=lambda b:hashlib.sha256(b).hexdigest()
        def stamp(path,prior=None):
            s=path.stat();ns=s.st_ctime_ns if prior is None else prior[3]
            i=s.st_ino if prior is None else prior[0]
            return f"{s.st_dev} {i} {ns//1000000000} {ns%1000000000}"
        def stable(path):return subprocess.check_output([self.probe,str(path)],text=True,timeout=5).strip()
        origin="HOST-FOUNDATION\nfresh\n"+"".join(stable(self.r/n)+"\n"+stamp(self.r/n)+"\n"+he((self.r/n).read_bytes())+"\n" for n in ("original","legacy","terminal.sqlite"))
        source="HOST-TERMINAL-1\na45e82cd-7402-4e1f-a7ae-5da33a307a25\n"+he(origin.encode())+"\n"+stable(self.r/"original")+"\n"+stable(self.r/"terminal.sqlite")+"\n24607\n"+he(base.body(0))+"\n"+he((self.r/"terminal.sqlite").read_bytes())+"\n"
        seal=self.seal.read_bytes().splitlines(keepends=True)
        self.assertEqual(seal[0],b"ROLL-ENROLL-2\n");self.assertEqual(seal[1].strip(),he(origin.encode()).encode())
        scope=h(b"".join(seal[:11]));raw=(self.d/"intent").read_bytes();permit=(self.d/"permit").read_bytes()
        self.assertEqual(len(raw),512);self.assertEqual(len(permit),512)
        self.assertEqual(h(raw[:480]),raw[480:]);self.assertEqual(h(permit[:480]),permit[480:])
        self.assertEqual(raw[:16],b"ROLL-INTENT-1".ljust(16,b"\0"));self.assertEqual(raw[16:48],scope)
        self.assertEqual(struct.unpack_from(">qi",raw,48),(2,1))
        self.assertEqual(raw[60:92].hex(),self.current)
        self.assertEqual(raw[92:124],h(stamp(self.d/"page0",self.before[0]["page0"]).encode()))
        self.assertEqual(raw[124:156],h(self.before[0]["page1"][-1]))
        self.assertEqual(raw[156:188],h(stamp(self.d/"page1",self.before[0]["page1"]).encode()))
        self.assertEqual(" ".join(map(str,struct.unpack_from(">qqqq",raw,188))),stamp(self.d/"bank1",self.before[0]["bank1"]))
        self.assertEqual(struct.unpack_from(">q",raw,220),(24607,));self.assertEqual(raw[228:260],h(base.body(0)))
        self.assertEqual(raw[260:292],h(source.encode()))
        self.assertEqual(" ".join(map(str,struct.unpack_from(">qqqq",raw,308))),stamp(self.d/"intent",self.before[0]["intent"]))
        self.assertEqual(" ".join(map(str,struct.unpack_from(">qqqq",raw,340))),stamp(self.d/"permit",self.before[0]["permit"]))
        self.assertEqual(raw[372:480],bytes(108))
        self.assertEqual(permit[:16],b"ROLL-PERMIT-1".ljust(16,b"\0"))
        self.assertEqual(permit[16:48],scope);self.assertEqual(permit[48:80],h(raw))
        self.assertEqual(permit[80:112],h(stamp(self.d/"intent").encode()));self.assertEqual(permit[112:480],bytes(368))
        self.assertEqual(t,he(("ROLL-RETRY-1\n"+he(permit)+"\n"+stamp(self.d/"permit")+"\n").encode()))

    def assert_pending_hold(self,t):
        for _ in range(2):
            self.assertEqual(self.pending(),t)
            self.held("inspect");self.held("read");self.held("next",self.current,3)
            self.held("begin-terminal",self.current)
        self.active_unchanged()

    def recovered(self,t):
        successor=self.call("retry-terminal",t)
        self.assertNotEqual(successor,self.current)
        self.assertEqual((self.d/"bank1").read_bytes(),(self.r/"original").read_bytes())
        self.assertEqual((self.d/"bank1").read_bytes(),base.body(0))
        self.active_unchanged()
        final=self.stable()
        for _ in range(2):
            self.assertEqual(self.call("read"),"3 "+hashlib.sha256(base.body(0)).hexdigest())
            self.assertEqual(self.call("inspect"),successor);self.assertEqual(self.stable(),final)
        self.held("retry-terminal",t);self.held("pending")
        self.assertEqual(self.ids,{x.name:x.stat().st_ino for x in self.d.iterdir()})
        self.assertLessEqual(sum(x.stat().st_size for x in self.d.iterdir()),2*98333+4*512)
        print("RETRY_READBACK original=24607 active=98333 files=7 exact_bytes=true repeated_cold=true",flush=True)
        return successor

    def test_preverification_kill_creates_no_intent_and_preserves_both_banks(self):
        self.start();self.kill("begin-terminal",self.current,"preverify")
        self.assertEqual(self.stable(),self.before)
        self.assertEqual(self.call("inspect"),self.current)

    def test_kill_after_intent_before_first_byte_needs_explicit_retry(self):
        self.start();self.kill("begin-terminal",self.current,"before")
        self.assertEqual(base.snap(self.d/"bank1"),self.before[0]["bank1"])
        self.assertEqual(base.snap(self.d/"page1"),self.before[0]["page1"])
        t=self.pending();self.verify_issued_bytes(t);self.assert_pending_hold(t);self.recovered(t)

    def test_kill_after_4096_bytes_repeated_retry_kill_exact_original_readback(self):
        self.start();self.kill("begin-terminal",self.current,"prefix")
        expected=base.body(0)[:4096]+base.body(1)[4096:]
        self.assertEqual((self.d/"bank1").read_bytes(),expected)
        t=self.pending();self.verify_issued_bytes(t);self.assert_pending_hold(t)
        self.kill("retry-terminal",t,"prefix")
        self.assertEqual((self.d/"bank1").read_bytes(),expected)
        self.assert_pending_hold(t);self.recovered(t)

    def test_kill_after_full_input_pass_before_page_publication(self):
        self.start();self.kill("begin-terminal",self.current,"full")
        self.assertEqual((self.d/"bank1").read_bytes(),base.body(0)+base.body(1)[len(base.body(0)):])
        self.assertEqual(base.snap(self.d/"page1"),self.before[0]["page1"])
        t=self.pending();self.verify_issued_bytes(t);self.assert_pending_hold(t);self.recovered(t)

    def test_kill_after_successful_explicit_retry_no_second_publication(self):
        self.start();self.kill("begin-terminal",self.current,"prefix");t=self.pending()
        self.kill("retry-terminal",t,"published")
        final=self.stable();self.active_unchanged()
        for _ in range(2):
            self.assertEqual(self.call("read"),"3 "+hashlib.sha256(base.body(0)).hexdigest())
            self.assertEqual(final,self.stable())
        self.held("retry-terminal",t)

    def test_bad_ticket_pin_source_and_unsupported_identity_do_not_write(self):
        self.start();self.kill("begin-terminal",self.current,"prefix");t=self.pending()
        for wrong in (self.current,"0"*64,"x"*64):self.held("retry-terminal",wrong)
        for mode in ("foreign-source","wrong-pin","wrong-bytes","unsupported"):
            self.held("retry-terminal",t,mode)
        self.assert_pending_hold(t);self.recovered(t)

    def test_live_reader_prevents_issuing_intent(self):
        self.start();p=self.blocked("reader")
        self.assertIn("busy",self.held("begin-terminal",self.current))
        self.assertIn("busy",self.held("retry-terminal","0"*64))
        p.stdin.write("x");p.stdin.flush();out,err=p.communicate(timeout=15)
        self.assertEqual(p.returncode,0,(out,err));self.assertEqual(self.stable(),self.before)

    def test_missing_intent_refuses_recovery_and_does_not_create_new_inode(self):
        self.start();self.kill("begin-terminal",self.current,"prefix");t=self.pending()
        (self.d/"intent").rename(self.r/"held-intent")
        self.held("retry-terminal",t);self.held("pending");self.held("inspect");self.active_unchanged()

    def test_missing_permit_refuses_recovery_and_does_not_create_new_inode(self):
        self.start();self.kill("begin-terminal",self.current,"prefix");t=self.pending()
        (self.d/"permit").rename(self.r/"held-permit")
        self.held("retry-terminal",t);self.held("pending");self.held("inspect");self.active_unchanged()

    def test_same_bytes_intent_new_inode_not_adopted(self):
        self.start();self.kill("begin-terminal",self.current,"prefix");t=self.pending()
        p=self.d/"intent";saved=self.r/"held-intent";p.rename(saved);p.write_bytes(saved.read_bytes());p.chmod(0o600)
        self.held("retry-terminal",t);self.held("pending");self.held("inspect");self.active_unchanged()

    def test_same_bytes_permit_new_inode_not_adopted(self):
        self.start();self.kill("begin-terminal",self.current,"prefix");t=self.pending()
        p=self.d/"permit";saved=self.r/"held-permit";p.rename(saved);p.write_bytes(saved.read_bytes());p.chmod(0o600)
        self.held("retry-terminal",t);self.held("pending");self.held("inspect");self.active_unchanged()

    def test_torn_or_rewritten_intent_refuses_recovery(self):
        self.start();self.kill("begin-terminal",self.current,"prefix");t=self.pending()
        p=self.d/"intent";b=p.read_bytes();p.write_bytes(b[:len(b)//2])
        self.held("retry-terminal",t);self.held("pending")
        p.write_bytes(b);self.held("retry-terminal",t);self.held("pending");self.active_unchanged()

    def test_torn_permit_refuses_recovery(self):
        self.start();self.kill("begin-terminal",self.current,"prefix");t=self.pending()
        p=self.d/"permit";b=p.read_bytes();p.write_bytes(b[:len(b)//2])
        self.held("retry-terminal",t);self.held("pending");self.active_unchanged()

    def test_torn_target_receipt_is_held_even_with_valid_intent(self):
        self.start();self.kill("begin-terminal",self.current,"prefix");t=self.pending()
        p=self.d/"page1";b=p.read_bytes();p.write_bytes(b[:271])
        self.held("retry-terminal",t);self.held("pending");self.held("inspect");self.active_unchanged()

    def test_unbound_generic_source_cannot_recover_using_terminal_source(self):
        self.start();self.kill("partial",self.current,0)
        self.assertEqual((self.d/"bank1").read_bytes(),base.body(0)[:4096]+base.body(1)[4096:])
        self.held("pending")
        # Even an independent caller deriving the exact ticket from an unresolved
        # generic intent's on-disk permit cannot substitute a terminal source later.
        p=self.d/"permit";s=p.stat();w=f"{s.st_dev} {s.st_ino} {s.st_ctime_ns//1000000000} {s.st_ctime_ns%1000000000}"
        h=lambda b:hashlib.sha256(b).hexdigest()
        t=h(("ROLL-RETRY-1\n"+h(p.read_bytes())+"\n"+w+"\n").encode())
        self.assertIn("different terminal source or pin",self.held("retry-terminal",t))
        self.held("inspect");self.active_unchanged()

    def test_same_inode_same_bytes_permit_rewrite_only_reauthorizes_exact_unchanged_intent(self):
        self.start();self.kill("begin-terminal",self.current,"prefix");old=self.pending()
        p=self.d/"permit";b=p.read_bytes();i=p.stat().st_ino;p.write_bytes(b)
        self.assertEqual(p.stat().st_ino,i)
        # This cooperative protocol does not claim protection against a malicious
        # same-UID rewrite of both witnesses. Rewriting only the same permit bytes
        # invalidates the old ticket; a fresh observation can still authorize ONLY
        # the original unchanged intent and original immutable terminal source.
        self.held("retry-terminal",old);new=self.pending();self.assertNotEqual(old,new)
        self.verify_issued_bytes(new)
        self.held("retry-terminal",new,"foreign-source");self.recovered(new)

    def test_insufficient_permit_change_witness_blocks_initial_write_and_cold_retry(self):
        self.start();p=self.d/"permit";s=p.stat()
        fixed=f"frozen-permit:{s.st_dev} {s.st_ino} {s.st_ctime_ns//1000000000} {s.st_ctime_ns%1000000000}"
        self.assertIn("permit clock",self.call("begin-terminal",self.current,fixed,ok=False))
        self.active_unchanged()
        self.assertEqual(base.snap(self.d/"bank1"),self.before[0]["bank1"])
        self.assertEqual(base.snap(self.d/"page1"),self.before[0]["page1"])
        # The bytes have completed issuance, but the injected witness remains insufficient.
        # No new clock or authority is inferred by cold inspection.
        h=lambda b:hashlib.sha256(b).hexdigest()
        t=h(("ROLL-RETRY-1\n"+h(p.read_bytes())+"\n"+fixed.split(":",1)[1]+"\n").encode())
        for _ in range(2):
            self.held("pending","-",fixed);self.held("retry-terminal",t,fixed)
        self.active_unchanged()

    def test_stale_epoch_even_same_source_cannot_retry_after_next_intent(self):
        self.start();self.kill("begin-terminal",self.current,"prefix");old=self.pending()
        old_intent=(self.d/"intent").read_bytes()
        active=self.recovered(old);active=self.call("next",active,4);self.current=self.call("next",active,5)
        self.kill("begin-terminal",self.current,"prefix");new=self.pending()
        self.assertNotEqual(old,new);self.held("retry-terminal",old)
        (self.d/"intent").write_bytes(old_intent)
        self.held("retry-terminal",new);self.held("retry-terminal",old);self.held("pending")
        self.assertEqual(self.originals(),self.fixed)

    def test_changed_original_terminal_database_refuses_retry_no_mutation(self):
        self.start();self.kill("begin-terminal",self.current,"prefix");t=self.pending()
        p=self.r/"terminal.sqlite";b=p.read_bytes();p.write_bytes(b[:-1]+bytes((b[-1]^1,)))
        self.held("retry-terminal",t);self.held("pending");self.held("inspect")
        p.write_bytes(b);self.held("retry-terminal",t);self.held("pending")
        self.assertEqual(base.snap(self.d/"bank0"),self.before[0]["bank0"])


if __name__=="__main__":unittest.main(verbosity=2)
