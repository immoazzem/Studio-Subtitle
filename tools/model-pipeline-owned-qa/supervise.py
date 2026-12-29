"""Own exactly one emulator session. Reap it independently of scenario verdict."""
import argparse
import os
from pathlib import Path
import signal
import subprocess
import time

SERIAL = 'emulator-5554'


def live_session(session):
    """Linux procfs: ignore zombies, but detect unexpected process groups in this session."""
    rows = []
    for p in Path('/proc').iterdir():
        if not p.name.isdecimal():
            continue
        try:
            row = (p/'stat').read_text().rsplit(')', 1)[1].split()
        except FileNotFoundError:
            continue
        if int(row[3]) == session and row[0] not in ('Z', 'X'):
            rows.append((int(p.name), int(row[2])))
    return rows


def wait_gone(proc, seconds, session=live_session):
    deadline = time.monotonic()+seconds
    while True:
        proc.poll()  # independently reap the actual direct launcher
        members = session(proc.pid)
        if proc.returncode is not None and not members:
            return True
        if time.monotonic() >= deadline:
            return False
        time.sleep(min(.2, max(0, deadline-time.monotonic())))


def device_rows(output):
    lines = output.splitlines()
    if not lines or lines[0] != 'List of devices attached':
        raise RuntimeError('Unexpected adb devices output')
    rows = [x.split() for x in lines[1:] if x.strip()]
    if any(len(x) != 2 for x in rows) or len({x[0] for x in rows}) != len(rows):
        raise RuntimeError('Malformed adb devices rows')
    return dict(rows)


def cleanup(proc, adb, grace=40, term=10, kill=10, session=live_session):
    errors = []
    requested_signals = set()
    requests = []
    def devices():
        rows = device_rows(adb('devices'))
        if set(rows)-{SERIAL}:
            errors.append('Unexpected nonowned adb serial observed (not touched)')
        return rows

    # Check both domains before shutdown. An already-dead launcher is allowed only with a
    # normal status and absent serial, never on a spontaneous nonzero or forgotten device.
    proc.poll()
    try:
        rows = devices()
        if SERIAL in rows:
            if proc.returncode is not None and not session(proc.pid):
                errors.append('Known serial survives already-dead launcher; refusing adb kill')
            else:
                try:
                    adb('-s',SERIAL,'emu','kill')
                    requests.append('adb emu kill')
                except Exception as exc:
                    errors.append(f'adb emu kill failed: {exc}')
    except Exception as exc:
        errors.append(f'Initial adb observation failed: {exc}')

    # Do not signal a naked PID (which could have been reused). Signal only live groups
    # observed in the unique isolated session whose id is the direct launcher pid.
    def force(sig):
        proc.poll()
        members = session(proc.pid)
        if not members:
            return
        for group in sorted({group for _, group in members}):
            if not any(g == group for _,g in session(proc.pid)):
                continue
            try:
                os.killpg(group, sig)
                if group == proc.pid and proc.returncode is None:
                    requested_signals.add(sig)
                requests.append(signal.Signals(sig).name)
            except ProcessLookupError:
                pass  # observed process exited between procfs and killpg
            except OSError as exc:
                errors.append(f'Owned group {group} signal failed: {exc}')

    if not wait_gone(proc,grace,session):
        force(signal.SIGTERM)
        if not wait_gone(proc,term,session):
            force(signal.SIGKILL)
            if not wait_gone(proc,kill,session):
                errors.append('Owned emulator session/launcher remains live after bounded escalation')

    rc = proc.poll()
    # A positive abnormal emulator exit is not equivalent to a signal we explicitly sent.
    if rc != 0 and not (rc is not None and -rc in requested_signals):
        errors.append(f'Unexpected emulator launcher exit={rc}')
    deadline = time.monotonic()+kill
    try:
        while True:
            if SERIAL not in devices():
                break
            if time.monotonic() >= deadline:
                errors.append('Owned emulator serial remains visible')
                break
            time.sleep(.2)
    except Exception as exc:
        errors.append(f'Final adb observation failed: {exc}')
    print(f'EMULATOR-CLEANUP launcher={proc.pid} reaped_exit={rc} requests={requests} live_session={session(proc.pid)} errors={errors}',flush=True)
    if session(proc.pid):
        errors.append('Owned session remains live at final observation')
    return 1 if errors else 0


def final_status(scenario, teardown):
    print(f'PIPELINE-OUTCOME scenario_exit={scenario} cleanup_exit={teardown}', flush=True)
    return scenario if scenario else teardown


def main():
    p=argparse.ArgumentParser()
    p.add_argument('--uid',type=int,required=True)
    p.add_argument('--gid',type=int,required=True)
    p.add_argument('--groups',required=True)
    p.add_argument('--scenario',required=True)
    p.add_argument('--log',required=True)
    p.add_argument('launcher',nargs=argparse.REMAINDER)
    args=p.parse_args()
    launcher=args.launcher
    if launcher[:1]==['--']:
        launcher=launcher[1:]
    assert launcher and launcher[0]==str(Path(os.environ['ANDROID_HOME'])/'emulator/emulator')
    assert launcher[1:5]==['-avd','pipeline','-port','5554']
    identity={}
    if os.geteuid()==0:
        assert args.uid!=0
        identity=dict(user=args.uid, group=args.gid, extra_groups=[int(x) for x in args.groups.split(',')])
    else:
        assert os.geteuid()==args.uid and os.getegid()==args.gid

    adb_path=str(Path(os.environ['ANDROID_HOME'])/'platform-tools/adb')
    def adb(*argv):
        result=subprocess.run([adb_path,*argv],text=True,capture_output=True,check=True,timeout=10,**identity)
        if result.stderr.strip():
            raise RuntimeError('Unexpected adb stderr: '+result.stderr.strip())
        return result.stdout

    # Precondition must be observed by the same adb identity that runs the scenario.
    if device_rows(adb('devices')):
        raise SystemExit('Refuse launch: existing adb device')
    with open(args.log,'wb') as log:
        proc=subprocess.Popen(launcher,stdout=log,stderr=subprocess.STDOUT,start_new_session=True)
    scenario=1
    # GitHub cancellation may deliver INT/TERM rather than let the scenario timeout.
    # Raise through the try/finally so cleanup still observes and reaps the launcher.
    def interrupt(signum, _frame):
        raise InterruptedError(f'Supervisor interrupted by signal {signum}')
    previous={sig:signal.signal(sig,interrupt) for sig in (signal.SIGINT,signal.SIGTERM)}
    try:
        assert os.getsid(proc.pid)==proc.pid and os.getpgid(proc.pid)==proc.pid
        print(f'Fresh dedicated emulator session={proc.pid}',flush=True)
        scenario=subprocess.run(['bash',args.scenario,'--scenario'],**identity).returncode
    finally:
        # A logcat race should be visible but diagnostics alone must not conceal or change the real verdict.
        try:
            print(adb('-s',SERIAL,'logcat','-d','-s','PipelineOwnedQA:I','OwnedFixtureQA:I','TestRunner:E','AndroidRuntime:E'))
        except Exception as exc:
            print(f'Emulator diagnostic logcat unavailable: {exc}',flush=True)
        teardown=cleanup(proc,adb)
        with open(args.log,'rb') as log:
            log.seek(max(0,os.fstat(log.fileno()).st_size-32768))
            print(log.read().decode(errors='replace').splitlines()[-35:],flush=True)
        exit_code=final_status(scenario,teardown)
        for sig,handler in previous.items():
            signal.signal(sig,handler)
    return exit_code


if __name__=='__main__':
    raise SystemExit(main())
