"""Independent fence, stale predecessor and torn-metadata controls on private ext4."""
import hashlib
import subprocess
import unittest

import test_banks as base


class Fences(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        base.Banks.setUpClass()
        cls.addClassCleanup(base.Banks.tearDownClass)
        cls.classes, cls.probe = base.Banks.classes, base.Banks.probe
        subprocess.run([*base.compiler(), "-source", "17", "-target", "17", "-Xlint:all,-options,-try", "-Werror",
                        "-cp", cls.classes.name, "-d", cls.classes.name, str(base.HERE / "FenceCli.java")], check=True)

    setUp = base.Banks.setUp
    originals = base.Banks.originals
    call = base.Banks.call
    blocked = base.Banks.blocked
    stable = base.Banks.stable
    held = base.Banks.held

    def cmd(self, op, *args):
        argv = base.Banks.cmd(self, op, *args)
        if op in ("race", "local-reader"):
            argv[4] = "com.studiosubtitle.FenceCli"
        return argv

    def test_two_processes_same_exact_ticket_publish_at_most_one_successor(self):
        ticket = self.call("fresh")
        original = base.snap(self.d / "bank0")
        one = self.blocked("race", ticket, 1)
        two = self.blocked("race", ticket, 2)
        for p in (one, two):
            p.stdin.write("x")
            p.stdin.flush()
        results = []
        for epoch, p in ((1, one), (2, two)):
            out, err = p.communicate(timeout=20)
            results.append((epoch, p.returncode, out.strip(), err))
        self.assertEqual(sorted(result[1] for result in results), [0, 9], results)
        winner = next(result for result in results if result[1] == 0)
        loser = next(result for result in results if result[1] == 9)
        self.assertRegex(loser[2], r"^HOLD (reader or writer busy|stale predecessor ticket)$")
        self.assertEqual(self.call("inspect"), winner[2])
        self.assertEqual(self.call("read"), "1 " + hashlib.sha256(base.body(winner[0])).hexdigest())
        self.assertEqual(base.snap(self.d / "bank0"), original)
        self.assertEqual(self.originals(), self.fixed)
        self.assertIn("stale", self.held("next", ticket, 3))

    def test_local_refusal_does_not_drop_external_lock(self):
        ticket = self.call("fresh")
        before = self.stable()
        p = self.blocked("local-reader", ticket, 1)
        self.assertIn("busy", self.held("next", ticket, 1))
        p.stdin.write("x")
        p.stdin.flush()
        out, err = p.communicate(timeout=15)
        self.assertEqual(p.returncode, 0, (out, err))
        self.assertEqual(out.strip(), "0 " + hashlib.sha256(base.body(0)).hexdigest())
        self.assertEqual(self.stable(), before)
        self.assertNotEqual(self.call("next", ticket, 1), ticket)

    def test_torn_page_rejected_read_only_on_two_cold_opens(self):
        ticket = self.call("fresh")
        ticket = self.call("next", ticket, 1)
        selected = self.d / "bank1"
        selected_before = base.snap(selected)
        # Discard only a suffix from the on-disk page, simulating incomplete metadata.
        with (self.d / "page1").open("r+b") as page:
            page.truncate(271)
        for _ in range(2):
            self.assertIn("partial page", self.held("inspect"))
            self.assertIn("partial page", self.held("next", ticket, 2))
        self.assertEqual(base.snap(selected), selected_before)
        self.assertEqual(self.originals(), self.fixed)

    def test_real_changed_original_rejected_read_only_on_two_cold_opens(self):
        ticket = self.call("fresh")
        (self.r / "original").write_bytes(base.body(2))
        for _ in range(2):
            self.assertIn("different physical enrollment or origin", self.held("inspect"))
            self.assertIn("different physical enrollment or origin", self.held("next", ticket, 1))


if __name__ == "__main__":
    unittest.main(verbosity=2)
