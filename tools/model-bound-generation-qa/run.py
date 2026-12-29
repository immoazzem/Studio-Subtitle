"""External peer holds its body across a literal target-process kill; independently reads app-private fixture bytes."""
import hashlib, importlib.util, os, re, subprocess
def module(name,path):
    spec=importlib.util.spec_from_file_location(name,path);m=importlib.util.module_from_spec(spec);spec.loader.exec_module(m);return m
os.environ.setdefault('STUDIO_PAUSE_CLASSES','unused-by-origin')
prior=module('owned','tools/model-pause-android-qa/run.py');old=prior.old;cold=prior.adbutil
def command(case,ui=False):
    cls=cold.TEST if ui else 'com.studiosubtitle.BoundPauseJourney'
    return ['adb','shell','am','instrument','-w','-e','modelFixture','loopback','-e','class',cls+'#'+case,cold.RUNNER]
def run(case,ui=False):
    p=subprocess.run(command(case,ui),stdout=subprocess.PIPE,stderr=subprocess.STDOUT,text=True,timeout=230)
    print(case,p.stdout,flush=True)
    assert p.returncode==0 and re.search(r'^OK \(1 test\)\s*$',p.stdout,re.M),case+' did not pass'
def artifact(d,complete=False):
    names=set(cold.adb('shell','run-as',cold.PACKAGE,'ls','-1',d).stdout.splitlines())
    expected={'writer.lock','prefix.part','prefix.part.anchor','receipt'}
    if complete:expected|={'candidate.bin','candidate.bin.anchor'}
    assert names==expected,(names,expected)
    prefix=prior.read(d+'/prefix.part');assert prefix==old.BODY[:old.N] and prior.read(d+'/prefix.part.anchor')==prefix
    if complete:
        cand=prior.read(d+'/candidate.bin');assert cand==old.BODY and prior.read(d+'/candidate.bin.anchor')==cand
        assert hashlib.sha256(cand).hexdigest()==old.PIN
    return prior.read(d+'/receipt')
def main():
    assert os.getenv('GITHUB_ACTIONS')=='true' and os.getenv('GITHUB_REF')=='refs/heads/qa/model-owned-generation-checkpoint'
    assert any(cold.adb('shell','getprop',k).stdout.strip()=='1' for k in ('ro.kernel.qemu','ro.boot.qemu'))
    assert cold.adb('shell','getprop','ro.build.version.sdk').stdout.strip()=='35'
    assert cold.adb('shell','getprop','ro.product.cpu.abi').stdout.strip()=='x86_64'
    def reset():assert cold.adb('shell','pm','clear',cold.PACKAGE).stdout.strip()=='Success'
    reset();run('neutralAndroidProviderReadyBeforeProductJourneys',True)
    reset();run('normalLegacyWinsAndStopKeepsVerifiedSibling',True)
    reset();run('claimHoldsPipelineAcrossObservedIdleToDurableMarker',True)
    reset();run('unknownOwnerMarkerBlocksNormalPipeline',True)
    reset() # No clear/reinstall/force-stop below this point, including across cold recovery.
    with old.OriginContext() as peer,prior.reverse(37372,peer.server.server_port):
        marker='no_backup/studio-model-owner-v1'
        live=subprocess.Popen(command('captureAndPauseForKill'),stdout=subprocess.PIPE,stderr=subprocess.STDOUT,text=True)
        try:
            def ack():
                if live.poll() is not None:raise AssertionError('writer ended early: '+live.communicate()[0])
                r=cold.adb('shell','run-as',cold.PACKAGE,'cat','files/bound-ack',check=False)
                m=re.fullmatch(r'([1-9][0-9]*) ([a-f0-9-]{36})',r.stdout.strip())
                return m.groups() if r.returncode==0 and m and cold.package_pids()==[m[1]] else None
            pid,g=cold.wait_for('exact live bound-generation Pause acknowledgment',ack,75)
            d='no_backup/studio-model-job-'+g
            saved=prior.read(marker);record=artifact(d)
            expected_marker=('STUDIO_MODEL_OWNER 2\n'+g+'\nqa-owned-original.bin\n'+hashlib.sha256(b'http://127.0.0.1:37372/model').hexdigest()+'\n24607\n'+old.PIN+'\n').encode('ascii')
            assert saved==expected_marker and g.encode() in record and hashlib.sha256(record[:-32]).digest()==record[-32:]
            assert peer.closed.wait(8) and peer.requests==[old.FIRST] and peer.offered==[8193]
            assert cold.package_pids()==[pid] and live.poll() is None
            cold.adb('shell','run-as',cold.PACKAGE,'kill','-9',pid)
            cold.wait_for('acknowledged PID gone',lambda:pid not in cold.package_pids())
            outcome=live.communicate(timeout=30)[0];print('actual PID',pid,'generation',g,'SIGKILL:',outcome,flush=True)
            assert re.search(r'shortMsg\s*=\s*Process crashed',outcome,re.I) and not re.search(r'^OK \(',outcome,re.M)
        finally:
            if live.poll() is None:live.terminate();live.communicate(timeout=15)
        for case,ui in [('coldReadDecoyWrongOwnerAndCapacity',False),('boundOwnerBlocksActualPipeline',True)]:
            run(case,ui);assert artifact(d)==record and prior.read(marker)==saved and peer.requests==[old.FIRST]
        peer.range_tag='"deliberately-stale"';run('staleRangeRetainsRealCheckpoint')
        assert artifact(d)==record and prior.read(marker)==saved and peer.requests==[old.FIRST,old.RANGE]
        peer.range_tag=old.TAG;run('exactRangeProducesVerifiedButStillOwned')
        done=artifact(d,True);assert done!=record and g.encode() in done and hashlib.sha256(done[:-32]).digest()==done[-32:]
        assert prior.read(marker)==saved and peer.requests==[old.FIRST,old.RANGE,old.RANGE]
        run('boundOwnerBlocksActualPipeline',True);assert artifact(d,True)==done and prior.read(marker)==saved
        run('wrongIdenticalInodeCannotReleaseThenRealCandidateCan');assert artifact(d,True)==done
        assert cold.adb('shell','run-as',cold.PACKAGE,'test','-e',marker,check=False).returncode==1
        run('boundOwnerReleasedThenActualPipeline',True);assert artifact(d,True)==done and peer.requests==[old.FIRST,old.RANGE,old.RANGE]
        print('External observations: source requests:',peer.requests,'prefix: 8193, candidate: 24607, SHA-256:',old.PIN,flush=True)
        print('10 targeted JUnit executions (9 distinct methods; repeated actual Pipeline when paused and verified), 1 provider-readiness JUnit; plus one intentionally killed process.',flush=True)
if __name__=='__main__':main()
