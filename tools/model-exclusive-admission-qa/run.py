#!/usr/bin/env python3
"""Outside-the-target observer for the disposable public emulator. Never clears between cold phases."""
from pathlib import Path
import hashlib, importlib.util, os, re, subprocess, sys
spec=importlib.util.spec_from_file_location("cold","scripts/qa-cold-model-runner.py")
cold=importlib.util.module_from_spec(spec); spec.loader.exec_module(cold)
pkg=cold.PACKAGE
def command(case):
    return ['adb','shell','am','instrument','-w','-e','modelFixture','loopback','-e','class',cold.TEST+'#'+case,cold.RUNNER]
def case(name, expected_failure=False):
    r=subprocess.run(command(name),stdout=subprocess.PIPE,stderr=subprocess.STDOUT,text=True,timeout=235)
    print(name,r.stdout,flush=True)
    if expected_failure:
        assert re.search(r'blocked Pipeline made an actual GET expected:<0> but was:<[1-9]\d*>',r.stdout), 'not the expected baseline failure'
        assert 'FAILURES!!!' in r.stdout and not re.search(r'^OK \(',r.stdout,re.M)
    else:
        assert r.returncode==0 and re.search(r'^OK \(1 test\)\s*$',r.stdout,re.M), name+' did not pass'
def reset():
    assert cold.adb('shell','pm','clear',pkg).stdout.strip()=='Success'
def read(path):
    return subprocess.run(['adb','exec-out','run-as',pkg,'cat',path],stdout=subprocess.PIPE,
                          stderr=subprocess.PIPE,check=True,timeout=20).stdout
def main():
    assert os.environ.get('GITHUB_ACTIONS')=='true' and os.environ.get('GITHUB_REF')=='refs/heads/qa/model-exclusive-admission'
    assert sum(cold.adb('shell','getprop',k).stdout.strip()=='1' for k in ('ro.kernel.qemu','ro.boot.qemu'))>0
    assert cold.adb('shell','getprop','ro.build.version.sdk').stdout.strip()=='35'
    assert cold.adb('shell','getprop','ro.product.cpu.abi').stdout.strip()=='x86_64'
    reset();case('neutralAndroidProviderReadyBeforeProductJourneys')
    reset();case('unknownOwnerMarkerBlocksNormalPipeline',expected_failure=True)
    print('RED: unchanged baseline Pipeline demonstrably issued HTTP despite the malformed marker.',flush=True)
    cold.adb('install','-r',sys.argv[1],timeout=120)
    for name in ('unknownOwnerMarkerBlocksNormalPipeline','claimHoldsPipelineAcrossObservedIdleToDurableMarker',
                 'normalLegacyWinsAndStopKeepsVerifiedSibling','unjournaledProviderRowAndUnresolvedInventoryCannotBeAdopted'):
        reset();case(name)
    reset()
    opened=subprocess.Popen(command('claimOneOfTwoOwnersThenWaitForKill'),text=True,stdout=subprocess.PIPE,stderr=subprocess.STDOUT)
    try:
        def acknowledged():
            if opened.poll() is not None: raise AssertionError('owner process exited before ack: '+opened.communicate()[0])
            r=cold.adb('shell','run-as',pkg,'cat','files/qa-exclusive-ack',check=False)
            val=r.stdout.strip()
            return val if r.returncode==0 and re.fullmatch(r'[1-9]\d* [0-9a-f-]{36}',val) and cold.package_pids()==[val.split()[0]] else False
        pid,g=cold.wait_for('acknowledged owner PID and generation',acknowledged,75).split()
        marker='no_backup/studio-model-owner-v1'
        candidate='no_backup/qa-exclusive-'+g+'.bin'
        before=read(marker); data=read(candidate);original=bytes((i*31+11)%256 for i in range(513))
        assert before==('STUDIO_MODEL_OWNER 1\n'+g+'\n').encode() and data==original
        assert hashlib.sha256(data).hexdigest()=='62b4a64a2838fe7ab7938515e8124c2a5d5ef8885929f8d10f1c04e251c04fd1'
        assert cold.package_pids()==[pid] and opened.poll() is None
        cold.adb('shell','run-as',pkg,'kill','-9',pid)
        cold.wait_for('acknowledged process gone',lambda: pid not in cold.package_pids())
        outcome=opened.communicate(timeout=30)[0];print('Intentional SIGKILL, PID',pid,outcome,flush=True)
        assert re.search(r'shortMsg\s*=\s*Process crashed',outcome,re.I) and not re.search(r'^OK \(',outcome,re.M)
    finally:
        if opened.poll() is None: opened.terminate();opened.communicate(timeout=15)
    assert read(marker)==before and read(candidate)==original
    case('coldPipelineRequiresExactVerifiedOwnerRelease')
    assert read(candidate)==original
    print('GREEN: 5 targeted device cases; 1 separate readiness control; one intentionally killed process (not counted as passed); no data clear/reinstall between cold phases.',flush=True)
if __name__=='__main__': main()
