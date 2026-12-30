"""Adversarial controls of the independent logcat/registry evidence parser."""
import unittest
from claimant_oracle import parse, verify

PID = 5620
OTHER_PID = 5190
JOB = '252afc6f-c11e-4c48-bd42-74bbc75a5150'
WRONG_JOB = '252afc6f-c11e-4c48-bd42-74bbc75a5151'

# Earlier successful rechecks, real native-live contention and native release on
# another thread are valid. The resumed readiness may need another attempt after
# the forced interval closes (e.g. an atomic UI state update retry).
EVENTS = [
    (1, 10, 51, 1, 'terminal', 'TRY', 0),
    (2, 10, 51, 1, 'terminal', 'ACQUIRE', 0),
    (3, 10, 51, 1, 'terminal', 'RELEASE', 0),
    (4, 20, 61, 2, 'native', 'TRY', 0),
    (5, 20, 61, 2, 'native', 'ACQUIRE', 0),
    (6, 10, 51, 3, 'other', 'TRY', 0),
    (7, 10, 51, 3, 'other', 'BUSY', 2),
    (8, 21, 62, 2, 'native', 'RELEASE', 0),
    (9, 30, 71, 4, 'readiness', 'TRY', 0),
    (10, 30, 71, 4, 'readiness', 'ACQUIRE', 0),
    (11, 10, 51, 5, 'terminal', 'TRY', 0),
    (12, 10, 51, 5, 'terminal', 'BUSY', 4),
    (13, 30, 71, 4, 'readiness', 'RELEASE', 0),
    (14, 30, 71, 6, 'readiness', 'TRY', 0),
    (15, 30, 71, 6, 'readiness', 'ACQUIRE', 0),
    (16, 30, 71, 6, 'readiness', 'RELEASE', 0),
    (17, 10, 51, 7, 'terminal', 'TRY', 0),
    (18, 10, 51, 7, 'terminal', 'ACQUIRE', 0),
    (19, 10, 51, 7, 'terminal', 'RELEASE', 0),
]


def log_line(event, pid=PID, job=JOB):
    seq, os_tid, java_tid, attempt, role, kind, holder = event
    return ' '.join(map(str, (seq,pid,os_tid,java_tid,attempt,role,kind,job,holder)))


def raw(events=EVENTS):
    return '\n'.join(log_line(e) for e in events) + '\n'


def check(log=None, **markers):
    defaults = dict(pid=str(PID), job=JOB, busy_count=12, ready_count=16, done_count=19)
    defaults.update(markers)
    return verify(raw() if log is None else log, **defaults)


class ClaimantOracle(unittest.TestCase):
    def test_positive_multi_readiness_and_cross_thread_native_close(self):
        got = check()
        self.assertEqual(got['native'].attempt, 2)
        self.assertEqual(got['native'].os_tid, 20)
        self.assertEqual(got['native_release'].os_tid, 21)
        self.assertEqual(got['readiness'].attempt, 4)
        self.assertEqual(got['rejected_terminal'].holder, 4)
        self.assertEqual(got['rejected_terminal'].attempt, 5)
        self.assertEqual(got['successful_terminal'].attempt, 7)
        self.assertEqual({r.job for r in got.values()}, {JOB})

    def test_other_process_and_initial_android_logcat_headers(self):
        header = '--------- beginning of main\n--------- beginning of system\n'
        before = log_line(EVENTS[0], OTHER_PID, WRONG_JOB) + '\n'
        self.assertEqual(check(header + before + raw())['readiness'].attempt, 4)
        self.assertEqual(check(raw()+log_line((20,32,74,8,'readiness','TRY',0))+'\n')['successful_terminal'].attempt, 7)

    def test_invalid_rows_cannot_disappear(self):
        for bad in [
            'junk', ' ', '--------- beginning of main',
            log_line(EVENTS[0]).replace(str(PID),'notpid',1),
            log_line(EVENTS[0]).replace(' 51 ',' 051 ',1),
            log_line(EVENTS[0]).replace(' terminal ',' terminal  '),
            log_line(EVENTS[0]).replace(JOB,JOB.upper()),
            log_line(EVENTS[0]).replace(' TRY ',' GUESSED '),
            log_line(EVENTS[0]).replace(' terminal ',' guess '),
            log_line(EVENTS[0]).replace(' 0',' 1'),
            log_line(EVENTS[11]).replace(' BUSY ',' ACQUIRE '),
        ]:
            with self.subTest(bad=bad), self.assertRaises(AssertionError):
                check(raw()+bad+'\n')

    def test_missing_duplicated_and_reordered_event(self):
        for events in [EVENTS[1:], EVENTS[:4]+EVENTS[5:], EVENTS[:8]+EVENTS[7:], EVENTS[:8]+EVENTS[9:11]+EVENTS[8:9]+EVENTS[11:]]:
            with self.subTest(events=events), self.assertRaises(AssertionError):
                check(raw(events))

    def test_missing_final_release(self):
        with self.assertRaises(AssertionError):check(raw(EVENTS[:-1]))
        with self.assertRaises(AssertionError):check(raw(EVENTS[:-1]), done_count=18)

    def test_different_generation_and_pid(self):
        changed = raw().replace(log_line(EVENTS[9]), log_line(EVENTS[9],job=WRONG_JOB))
        with self.assertRaises(AssertionError):check(changed)
        changed = raw().replace(log_line(EVENTS[9]), log_line(EVENTS[9],pid=OTHER_PID))
        with self.assertRaises(AssertionError):check(changed)
        with self.assertRaises(AssertionError):check(job=WRONG_JOB)
        with self.assertRaises(AssertionError):check(pid=OTHER_PID)

    def test_wrong_busy_holder(self):
        busy = log_line(EVENTS[11]);changed = busy[:-1]+'2'
        with self.assertRaises(AssertionError):check(raw().replace(busy,changed))
        # The actual writer belongs to an unrelated role; both TRY and ACQUIRE
        # plus RELEASE are individually consistent, so phase validation matters.
        changed = raw()
        for i in [8,9,12]:
            line=log_line(EVENTS[i]);changed=changed.replace(line,line.replace(' readiness ',' other '))
        with self.assertRaises(AssertionError):check(changed)

    def test_claimant_thread_and_release_identity(self):
        start=log_line(EVENTS[8]);claim=log_line(EVENTS[9])
        changed=raw().replace(claim,claim.replace(' 30 71 ',' 31 72 '))
        with self.assertRaises(AssertionError):check(changed)
        changed=raw().replace(start,start.replace(' 30 71 ',' 10 51 ')).replace(claim,claim.replace(' 30 71 ',' 10 51 '))
        with self.assertRaises(AssertionError):check(changed)
        release=log_line(EVENTS[12]);changed=raw().replace(release,release.replace(' 4 readiness ',' 2 native '))
        with self.assertRaises(AssertionError):check(changed)

    def test_reused_attempt_ID(self):
        changed=raw()
        for event in EVENTS[-3:]:
            line=log_line(event);changed=changed.replace(line,line.replace(' 7 terminal ',' 5 terminal '))
        with self.assertRaises(AssertionError):check(changed)

    def test_unresolved_attempt_and_overlapping_registration(self):
        changed=raw().replace(log_line(EVENTS[5]), log_line((6,10,51,3,'other','ACQUIRE',0)))
        with self.assertRaises(AssertionError):check(changed)
        changed=raw().replace(log_line(EVENTS[6]), log_line((7,10,51,3,'other','ACQUIRE',0)))
        with self.assertRaises(AssertionError):check(changed)
        changed=raw().replace(log_line(EVENTS[6]), log_line((7,10,51,4,'other','TRY',0)))
        with self.assertRaises(AssertionError):check(changed)

    def test_wrong_boundaries(self):
        for values in [dict(busy_count=7),dict(busy_count=11),dict(busy_count=13),dict(ready_count=15),dict(ready_count=18),dict(ready_count=12),dict(done_count=20),dict(done_count=17),dict(done_count=True)]:
            with self.subTest(values=values),self.assertRaises(AssertionError):check(**values)

    def test_multiple_native_claims_and_wrong_recheck_thread(self):
        changed=raw().replace(' 1 terminal ',' 1 native ')
        with self.assertRaises(AssertionError):check(changed)
        changed=raw()
        for event in EVENTS[-3:]:
            line=log_line(event);changed=changed.replace(line,line.replace(' 10 51 ',' 15 57 '))
        with self.assertRaises(AssertionError):check(changed)

    def test_explicit_source_cleanup_cutoff(self):
        self.assertEqual(check(source_count=8)['native_release'].seq,8)
        for bad in (7,9,10,11,12,0,-1,True):
            with self.subTest(bad=bad),self.assertRaises(AssertionError):check(source_count=bad)

    def test_parse_empty_and_only_headers(self):
        for text in ('', '--------- beginning of main\n'):
            with self.subTest(text=text),self.assertRaises(AssertionError):parse(text)


if __name__ == '__main__':
    unittest.main(verbosity=2)
