#!/usr/bin/env python3
"""Independent outside-the-app observations; exact wire requests and file readbacks, no system-row edits."""
import contextlib
import hashlib
import http.server
import importlib.util
import os
import re
import subprocess
import threading

def module(name, filename):
    spec=importlib.util.spec_from_file_location(name, filename)
    m=importlib.util.module_from_spec(spec)
    spec.loader.exec_module(m)
    return m

old=module('receipt_fixture','tools/model-pause-receipt-qa/test_pause.py')
adbutil=module('adb_fixture','scripts/qa-cold-model-runner.py')
adb, wait, pids, pkg = adbutil.adb, adbutil.wait_for, adbutil.package_pids, adbutil.PACKAGE
D='no_backup/qa-owned-loopback'

def command(method):
    return ['adb','shell','am','instrument','-w','-e','ownedProof','isolated-loopback','-e','class',
            'com.studiosubtitle.ownedqa.OwnedPauseTest#'+method, adbutil.RUNNER]

def run(method):
    p=subprocess.run(command(method),text=True,stdout=subprocess.PIPE,stderr=subprocess.STDOUT, timeout=100)
    print(method, p.stdout, flush=True)
    assert p.returncode==0 and re.search(r'^OK \(1 test\)\s*$',p.stdout,re.M), 'failed '+method

def read(relative):
    return subprocess.run(['adb','exec-out','run-as',pkg,'cat',relative],check=True,stdout=subprocess.PIPE,
                          stderr=subprocess.PIPE,timeout=15).stdout

def files():
    names=adb('shell','run-as',pkg,'ls','-1',D).stdout.splitlines()
    parts=[n for n in names if re.fullmatch(r'[a-f0-9-]+\.part',n)]
    assert len(parts)==1 and set(names)=={'writer.lock','receipt',parts[0]}, names
    return parts[0], read(D+'/'+parts[0]), read(D+'/receipt')

@contextlib.contextmanager
def reverse(device,host):
    adb('reverse','tcp:'+str(device),'tcp:'+str(host))
    try: yield
    finally: adb('reverse','--remove','tcp:'+str(device))

@contextlib.contextmanager
def neutral():
    ready=threading.Event(); release=threading.Event()
    class Handler(http.server.BaseHTTPRequestHandler):
        protocol_version='HTTP/1.1'
        def log_message(self,*_): pass
        def do_GET(self):
            if self.path!='/legacy':
                self.send_error(404);return
            self.send_response(200)
            self.send_header('Content-Length','16384'); self.send_header('ETag','"neutral"')
            self.send_header('Connection','close'); self.end_headers()
            self.wfile.write(b'L'*8192); self.wfile.flush(); ready.set()
            if release.wait(70):
                self.wfile.write(b'L'*8192); self.wfile.flush()
    with http.server.ThreadingHTTPServer(('127.0.0.1',0),Handler) as s:
        th=threading.Thread(target=s.serve_forever,daemon=True); th.start()
        try:
            with reverse(37373,s.server_port): yield ready,release
        finally:
            release.set();s.shutdown();th.join()

def main():
    if os.environ.get('GITHUB_ACTIONS')!='true' or os.environ.get('GITHUB_REF')!='refs/heads/qa/model-pause-android-owned-loopback':
        raise SystemExit('Disposable public QA only')
    assert any(adb('shell','getprop',k).stdout.strip()=='1' for k in ('ro.kernel.qemu','ro.boot.qemu'))
    assert adb('shell','getprop','ro.build.version.sdk').stdout.strip()=='35'
    assert adb('shell','getprop','ro.product.cpu.abi').stdout.strip()=='x86_64'
    # Brand new workflow emulator; do not clear data, stop a transfer or change any system setting.
    assert hashlib.sha256(old.BODY).hexdigest()==old.PIN
    with old.OriginContext() as origin, reverse(37372,origin.server.server_port):
        expected=[old.FIRST]
        first=subprocess.Popen(command('pauseThenWaitForHostKill'),text=True,stdout=subprocess.PIPE,stderr=subprocess.STDOUT)
        try:
            def ack():
                if first.poll() is not None: raise AssertionError('prephase exited before ACK: '+first.communicate()[0])
                r=adb('shell','run-as',pkg,'cat','files/qa-owned-ack',check=False)
                val=r.stdout.strip()
                return val if r.returncode==0 and re.fullmatch(r'[1-9][0-9]*',val) and pids()==[val] else None
            pid=wait('exact acknowledged app PID',ack,75)
            assert origin.closed.wait(8),'first response not closed while remainder withheld'
            before=files()
            assert before[1]==old.BODY[:old.N] and origin.requests==expected and origin.offered==[old.N]
            assert pids()==[pid] and first.poll() is None
            adb('shell','run-as',pkg,'kill','-9',pid)
            wait('acknowledged PID gone',lambda:pid not in pids())
            crashed=first.communicate(timeout=25)[0]
            print('ACK 8193; peer closed; exact app PID',pid,'killed:',crashed, flush=True)
            assert re.search(r'shortMsg\s*=\s*Process crashed',crashed,re.I) and not re.search(r'^OK \(',crashed,re.M)
        finally:
            if first.poll() is None:
                first.terminate(); first.communicate(timeout=10)
        for case in ('inspectColdOffline','unresolvedPreparingPreventsNetworkAndIsNotAdopted'):
            run(case)
            assert files()==before and origin.requests==expected, 'offline/blocked command changed prefix or made GET'
        print('Cold inspection + unresolved legacy journal: 0 GETs; original prefix and receipt identical.', flush=True)
        origin.range_tag='"current-B"'
        run('staleResponseDoesNotAlterCheckpoint')
        expected.append(old.RANGE)
        assert files()==before and origin.requests==expected, origin.requests
        print('Stale 206: exact range + original If-Match; 8193->8193 saved bytes, receipt identical.',flush=True)
        origin.range_tag=old.TAG
        run('explicitResumeVerifiesOriginal')
        expected.append(old.RANGE)
        verified=files()
        assert verified[0]==before[0] and verified[1]==old.BODY and verified[2]!=before[2]
        assert hashlib.sha256(verified[1]).hexdigest()==old.PIN and origin.requests==expected,origin.requests
        run('alreadyVerifiedMakesNoRequest')
        assert files()==verified and origin.requests==expected
        with neutral() as (ready,release):
            run('liveAndroidRowRefusesWithoutCancelling')
            assert ready.wait(10) and files()==verified and origin.requests==expected
            release.set()
            run('untouchedAndroidRowFinishes')
            assert files()==verified and origin.requests==expected
        print('Model origin requests:',origin.requests,flush=True)
        print('All 24607 original bytes: SHA-256',old.PIN,flush=True)
        print('7 Android JUnit cases + one deliberately killed acknowledged prephase; no full weights or product route.',flush=True)

if __name__=='__main__':
    main()
