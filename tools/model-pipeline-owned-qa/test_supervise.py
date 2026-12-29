"""Real subprocess sessions, signals and reaping, with a scripted adb boundary."""
import os
import signal
import subprocess
import sys
import tempfile
import time
import unittest

from supervise import cleanup, device_rows, final_status, live_session, SERIAL


class Standin:
    def __init__(self, proc, *, serial=True, nonowned=False, adb_error=False, stays=False, graceful=False):
        self.proc=proc
        self.serial=serial
        self.nonowned=nonowned
        self.adb_error=adb_error
        self.stays=stays
        self.graceful=graceful
        self.calls=[]
    def __call__(self,*argv):
        self.calls.append(argv)
        if argv==('devices',):
            if self.proc.poll() is not None and not self.stays:
                self.serial=False
            return 'List of devices attached\n'+(SERIAL+'\tdevice\n' if self.serial else '')+('physical-phone\tdevice\n' if self.nonowned else '')
        if argv==('-s',SERIAL,'emu','kill'):
            if self.adb_error:
                raise RuntimeError('simulated unexpected adb failure')
            if self.graceful:
                self.proc.stdin.write(b'x')
                self.proc.stdin.flush()
            return 'OK'
        raise AssertionError('Unexpected adb command: '+repr(argv))


class CleanupTests(unittest.TestCase):
    def spawn(self, code):
        p=subprocess.Popen([sys.executable,'-u','-c',code],stdin=subprocess.PIPE,stdout=subprocess.PIPE,
                           stderr=subprocess.PIPE,start_new_session=True)
        self.addCleanup(self.reap,p)
        self.assertEqual(p.stdout.readline(),b'ready\n')
        return p
    def reap(self,p):
        if live_session(p.pid):
            os.killpg(p.pid,signal.SIGKILL)
        p.wait(timeout=3)
        p.stdin.close();p.stdout.close();p.stderr.close()
    def run_cleanup(self,p,adb):
        status=cleanup(p,adb,grace=.15,term=.15,kill=.3)
        self.assertIsNotNone(p.returncode)
        self.assertFalse(live_session(p.pid))
        return status
    def test_graceful_and_already_dead_success(self):
        p=self.spawn("import sys; print('ready'); sys.stdin.buffer.read(1)")
        self.assertEqual(self.run_cleanup(p,Standin(p,graceful=True)),0)
        self.assertEqual(p.returncode,0)
        p=self.spawn("print('ready')")
        p.wait(timeout=2)
        self.assertEqual(self.run_cleanup(p,Standin(p,serial=False)),0)
    def test_linger_then_term_and_kill_real_signals(self):
        p=self.spawn("import time; print('ready'); time.sleep(30)")
        self.assertEqual(self.run_cleanup(p,Standin(p)),0)
        self.assertEqual(p.returncode,-signal.SIGTERM)
        p=self.spawn("import signal,time; signal.signal(signal.SIGTERM,signal.SIG_IGN); print('ready'); time.sleep(30)")
        self.assertEqual(self.run_cleanup(p,Standin(p)),0)
        self.assertEqual(p.returncode,-signal.SIGKILL)
    def test_unexpected_exit_adb_error_stale_serial_remain_failures(self):
        p=self.spawn("import sys; print('ready'); sys.exit(3)")
        p.wait(timeout=2)
        self.assertEqual(self.run_cleanup(p,Standin(p,serial=False)),1)
        p=self.spawn("import time; print('ready'); time.sleep(30)")
        self.assertEqual(self.run_cleanup(p,Standin(p,adb_error=True)),1)
        p=self.spawn("print('ready')")
        p.wait(timeout=2)
        adb=Standin(p,stays=True)
        self.assertEqual(self.run_cleanup(p,adb),1)
        self.assertNotIn(('-s',SERIAL,'emu','kill'),adb.calls)
    def test_nonowned_neither_killed_nor_hidden_and_scenario_exit_preserved(self):
        stranger=self.spawn("import time; print('ready'); time.sleep(30)")
        p=self.spawn("import time; print('ready'); time.sleep(30)")
        adb=Standin(p,nonowned=True)
        self.assertEqual(self.run_cleanup(p,adb),1)
        self.assertIsNone(stranger.poll())
        self.assertTrue(live_session(stranger.pid))
        self.assertTrue(all('physical-phone' not in call for call in adb.calls))
        for s,t,expected in [(0,0,0),(0,1,1),(3,0,3),(3,1,3)]:
            self.assertEqual(final_status(s,t),expected)
    def test_device_parse_refuses_ambiguous_output(self):
        for s in ['bad', 'List of devices attached\nemulator-5554\n', 'List of devices attached\na device\na offline\n']:
            with self.assertRaises(RuntimeError):device_rows(s)


if __name__=='__main__': unittest.main()
