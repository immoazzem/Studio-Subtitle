#!/usr/bin/env python3
"""Independent readback of atomic replacement of one synthetic private slot; emulator only."""
import argparse
import hashlib
import json
import os
import re
import shlex
import stat
import subprocess
import uuid

import run as journey
from prepare import guard
from repeat_peer import BODY, PIN, FIRST, TOTAL, Peer, Response

cold, prior = journey.cold, journey.prior
DIR = "no_backup/studio-owned-publication-fixture-v1"
TARGET = DIR+"/synthetic-slot.bin"
MARKER = journey.MARKER
OLD = b'O'*TOTAL
WRONG_BODY = bytes([BODY[0]^1])+BODY[1:]
assert len(OLD) == len(WRONG_BODY) == TOTAL and OLD != BODY and WRONG_BODY != BODY


def adb(*args, **kwargs):
    return cold.adb("shell", "run-as", cold.PACKAGE, *args, **kwargs)



PHASES = frozenset("ENTRY DISPATCH_REJECT_PHASE DISPATCH_REJECT_GENERATION OWNER_HINT LEASE REOPEN_SQL CHECK_ID OWNER_PIN SLOT_STATE OLD_PIN CREATE STREAM FORCE CLOSE_CANDIDATE READBACK LINK DIR_SYNC STAGED_VERIFY PRE_RENAME_WAIT WAIT_ARMED WAIT_NOT_ARMED PRE_RENAME_VERIFY RENAME FINAL_SYNC FINAL_VERIFY LEASE_CLOSE COMPLETE".split())
UI_CODES = "VERIFIED PUBLISHING HELD WAIT STAGED PUBLISHED SETTLED PUBLISH SETTLE".split()


def fixed_file(path, expected, cap, lstat, bounded_read):
    """Read at most cap+1 bytes, with non-following identity checks at both ends.

    The directory and file names are fixed by the fixture, not a UI/path hint.
    Host snapshots are observations, not a concurrency or trust boundary: hostile
    same-UID swaps between stat and open are outside this synthetic fixture.
    """
    before = lstat(path)
    if before is None:
        return {'state':'absent'}
    mode, dev, ino, size, links = before
    details = {'device':dev, 'inode':ino, 'size':size, 'links':links}
    if not stat.S_ISREG(mode):
        return {'state':'nonregular', **details}
    if size < 0 or size > cap:
        return {'state':'oversize', **details}
    actual = bounded_read(path, cap+1)
    after = lstat(path)
    if before != after or len(actual) != size or len(actual) > cap:
        return {'state':'unstable', **details}
    return {'state':'regular', **details, 'sha256':hashlib.sha256(actual).hexdigest(), 'exact':actual==expected}


def collect_probes(probes):
    results = {}
    for label, probe in probes.items():
        try:
            results[label] = probe()
        except Exception as exc:
            # Diagnostics must not replace the failure or expose arbitrary messages.
            results[label] = {'error':type(exc).__name__}
    return results


def count_unknown(total, entries):
    if not isinstance(total, int) or total < 0 or any('state' not in e for e in entries):
        return None
    known = sum(e['state'] != 'absent' for e in entries)
    return total-known if total >= known else None


def parse_trace(log, pid):
    events, ui = [], []
    if not re.fullmatch(r'[1-9][0-9]*',pid):
        raise ValueError('invalid diagnostic PID')
    for line in log.splitlines():
        m = re.fullmatch(r'I/(OwnedPubDiag|OwnedPubUI)\(\s*([1-9][0-9]*)\): (.{1,200})',line)
        if not m or m[2]!=pid:
            continue
        tag, _, msg = m.groups()
        if tag == 'OwnedPubDiag':
            phase = re.fullmatch(r'PHASE=([A-Z_]+)',msg)
            refusal = re.fullmatch(r'REFUSE=([A-Z_]+) TYPE=([A-Za-z][A-Za-z0-9_]{0,62}) ROOT=([A-Za-z][A-Za-z0-9_]{0,62})',msg)
            if (phase and phase[1] in PHASES) or (refusal and refusal[1] in PHASES):
                events.append(msg)
        elif msg.startswith('UI='):
            codes = msg[3:].split(',')
            if codes == ['NONE'] or (codes and codes == [code for code in UI_CODES if code in codes]):
                ui.append(msg[3:])
    return {'diagnostic':events,'ui':ui}


def fixed_lstat(path, route):
    # Toybox stat defaults to lstat (no -L). Raw mode catches symlinks/FIFOs.
    r = cold.adb('shell','-T',*route,'stat','-c','%f:%d:%i:%s:%h',path,check=False,timeout=5)
    if r.returncode != 0:
        if 'No such file or directory' in r.stdout:
            return None
        raise OSError('fixed lstat failed')
    m = re.fullmatch(r'([0-9a-fA-F]+):([0-9]+):([0-9]+):([0-9]+):([0-9]+)',r.stdout.strip())
    if not m:
        raise ValueError('unrecognized fixed lstat result')
    return (int(m[1],16), *(int(x) for x in m.groups()[1:]))


def bounded_adb_read(path, cap, route):
    # No raw unbounded cat; inspect a maximum known-fixture extent. The lstat
    # checks surrounding this read reject links and changing identities.
    p = subprocess.run(['adb','shell','-T',*route,'head','-c',str(cap),path],
                       stdout=subprocess.PIPE,stderr=subprocess.PIPE,timeout=5)
    if p.returncode != 0 or p.stderr or len(p.stdout)>cap:
        raise OSError('fixed bounded read failed')
    return p.stdout


def slot_count(route):
    identity = fixed_lstat(DIR,route)
    if identity is None:
        return 0
    if not stat.S_ISDIR(identity[0]):
        raise ValueError('slot directory is not regular')
    # Count NUL-delimited entries without transferring names or reading any unknown entry.
    command = "set -o pipefail; find " + shlex.quote(DIR) + " -mindepth 1 -maxdepth 1 -print0 | tr -cd '\\000' | wc -c"
    # run-as executes a shell so the pipeline operates under the fixture UID.
    r = cold.adb('shell','-T',*route,'sh','-c',shlex.quote(command),timeout=5)
    if not re.fullmatch(r'[0-9]+',r.stdout.strip()) or fixed_lstat(DIR,route)!=identity:
        raise ValueError('inconclusive slot inventory')
    return int(r.stdout.strip())


def disk_snapshot(g, db, peer, decoy=False):
    assert re.fullmatch(r'[a-f0-9-]{36}',g) and str(uuid.UUID(g))==g
    private = ['run-as',cold.PACKAGE]
    sample = {'target':(TARGET,OLD,TOTAL), 'candidate':(DIR+'/candidate-'+g+'.part',b'*' if decoy else BODY,TOTAL),
              'anchor':(DIR+'/candidate-'+g+'.anchor',BODY,TOTAL),
              'owner':(MARKER,journey.marker_expected(g),len(journey.marker_expected(g))),
              'archive':(DIR+'/owner-settled-'+g,journey.marker_expected(g),len(journey.marker_expected(g))),
              'sqlite':('no_backup/studio-model-job-'+g+'/chunks.sqlite',db,len(db))}
    probes = {}
    def file_probe(path, expected, cap, route):
        def lstat(name):
            # Do not descend into a substituted fixture or DB directory.
            if name.startswith(DIR+'/') or name.startswith('no_backup/studio-model-job-'):
                parent = name.rsplit('/',1)[0]
                st = fixed_lstat(parent,route)
                if st is None: return None
                if not stat.S_ISDIR(st[0]): raise ValueError('fixed parent is not directory')
            return fixed_lstat(name,route)
        return fixed_file(path,expected,cap,lstat,lambda name,n:bounded_adb_read(name,n,route))
    for label,(path,expected,cap) in sample.items():
        probes[label] = lambda path=path,expected=expected,cap=cap: file_probe(path,expected,cap,private)
    for path,expected in journey.SENTINELS.items():
        label = 'external_sentinel' if path.startswith('/') else 'legacy_sentinel'
        route = journey.external_route if path.startswith('/') else private
        probes[label] = lambda path=path,expected=expected,route=route: file_probe(path,expected,len(expected),route if route is not None else private)
    probes['slot_count'] = lambda: slot_count(private)
    def wire():
        with peer.lock:
            return {'requests':len(peer.requests),'original_exact':peer.requests==[FIRST], 'offered_exact':peer.offered==[(0,0,TOTAL)]}
    probes['wire'] = wire
    results = collect_probes(probes)
    results['unknown_count'] = count_unknown(results['slot_count'],[results[k] for k in ('target','candidate','anchor','archive')])
    return results


def diagnostic_trace(seen, expected_pid=None):
    route = ['run-as',cold.PACKAGE]
    raw = bounded_adb_read('files/pipeline-cold-pid',16,route).decode('ascii')
    if not re.fullmatch(r'[1-9][0-9]*',raw) or raw in seen or (expected_pid is not None and raw!=expected_pid):
        raise ValueError('missing distinct attempted test PID')
    log = cold.adb('logcat','-d','-v','brief','--pid='+raw,'-t','300','-s','OwnedPubDiag:I','OwnedPubUI:I',timeout=5).stdout
    return {'pid':raw,**parse_trace(log,raw)}


def parse_audit(log, pid, generation, candidate_inode=None):
    """Best-effort enforcing link denial correlation; absence proves nothing."""
    assert re.fullmatch(r'[1-9][0-9]*',pid)
    assert str(uuid.UUID(generation))==generation
    candidate='candidate-'+generation+'.part'
    matches=0
    for line in log.splitlines():
        m=re.fullmatch(r'[VDIWEF]/(?:auditd|audit|avc)\(\s*([0-9]+)\): (.{1,2048})',line)
        if not m: continue
        sender,msg=m.groups()
        if not re.search(r'\bavc:\s*denied\s+\{\s*link\s*\}',msg): continue
        if not re.search(r'(?:^|\s)tclass=file(?:$|\s)',msg) or not re.search(r'(?:^|\s)permissive=0(?:$|\s)',msg): continue
        if sender!=pid and not re.search(r'(?:^|\s)pid='+re.escape(pid)+r'(?:$|\s)',msg) and not re.search(r'(?:^|\s)(?:comm|pkg|package)="'+re.escape(cold.PACKAGE)+r'"(?:$|\s)',msg):
            continue
        exact_name=re.search(r'(?:^|\s)name=(?:"'+re.escape(candidate)+r'"|'+re.escape(candidate)+r')(?:$|\s)',msg)
        exact_inode = isinstance(candidate_inode,int) and candidate_inode>0 and re.search(r'(?:^|\s)ino='+str(candidate_inode)+r'(?:$|\s)',msg)
        if exact_name or exact_inode: matches+=1
    return {'enforcing_denial_observed':matches>0,'matching_records':matches}


def audit_snapshot(g, trace, disk):
    if 'pid' not in trace:
        return {'enforcing_denial_observed':False,'matching_records':0}
    candidate=disk.get('candidate',{})
    inode=candidate.get('inode') if candidate.get('state')=='regular' else None
    log=cold.adb('logcat','-b','all','-d','-v','brief','-t','1000','-s','auditd:V','audit:V','avc:V',check=False,timeout=5)
    if log.returncode!=0:
        raise OSError('audit log unavailable')
    return parse_audit(log.stdout,trace['pid'],g,inode)


def compare_snapshot(before, after):
    # Both pin equality and identity equality matter. A missing/error is not proof.
    return {key: (key in before and before[key]==after.get(key) and 'error' not in before[key]
                  and before[key].get('state')=='regular' and before[key].get('exact') is True)
            for key in ('target','owner','sqlite','external_sentinel','legacy_sentinel')}


def report_witness(label,g,db,peer,seen,before,decoy=False):
    # Separate probes run before teardown. One failure cannot erase the others.
    results = collect_probes({'trace':lambda:diagnostic_trace(seen), 'disk':lambda:disk_snapshot(g,db,peer,decoy)})
    if 'error' not in results['disk']:
        results['baseline_unchanged'] = compare_snapshot(before,results['disk'])
    if label=='UNEXPECTED_PUBLISH_FAILURE':
        results.update(collect_probes({'audit':lambda:audit_snapshot(g,results['trace'],results['disk'])}))
    print('PUBLICATION-WITNESS',label,json.dumps(results,sort_keys=True,separators=(',',':')),flush=True)
    return results


def clean_slot(original):
    assert original['unknown_count']==0 and original['slot_count']==1
    assert all(original[key]['state']=='regular' and original[key]['exact'] for key in ('target','owner','sqlite','external_sentinel','legacy_sentinel'))
    assert all(original[key]['state']=='absent' for key in ('candidate','anchor','archive'))
    assert original['wire']=={'requests':1,'original_exact':True,'offered_exact':True}
    return original


class MissingPhaseTrace(AssertionError):
    pass


def require_controlled_trace(trace):
    assert 'HELD' in trace['ui'],trace
    expected=['PHASE='+k for k in 'ENTRY OWNER_HINT LEASE REOPEN_SQL CHECK_ID OWNER_PIN SLOT_STATE'.split()]+['REFUSE=SLOT_STATE TYPE=IOException ROOT=IOException']
    if not trace['diagnostic']:
        raise MissingPhaseTrace('controlled refusal has no worker phase trace')
    assert trace['diagnostic']==expected,trace


def controlled_refusal(g, stage, peer, db, seen, before, baseline=False):
    previous = set(seen)
    try:
        journey.run('publicationDiagnosticControlledRefusal')
    except BaseException:
        try:
            report_witness('CONTROLLED_NEGATIVE_FAILED',g,db,peer,previous,before,decoy=True)
        except Exception as exc:
            print('PUBLICATION-WITNESS failed',type(exc).__name__,flush=True)
        raise
    journey.unique_cold_pid(seen)
    results=report_witness('CONTROLLED_NEGATIVE',g,db,peer,previous,before,decoy=True)
    trace=results['trace']; disk=results['disk']
    assert trace['pid'] in seen-previous,trace
    assert all(results['baseline_unchanged'].values()),results
    c=disk['candidate']
    assert c['state']=='regular' and c['exact'] and c['size']==1 and c['links']==1, c
    assert disk['anchor']['state']==disk['archive']['state']=='absent'
    assert disk['unknown_count']==0 and disk['slot_count']==2 and disk['wire']==before['wire']
    if baseline:
        # Exact old publisher has the real action/UI and refuses the very same
        # injected file; only the new diagnostic is absent. All independent
        # bytes, identity and UI checks above still have to pass first.
        try:
            require_controlled_trace(trace)
        except MissingPhaseTrace:
            print('EXPECTED RED: exact previous publisher has confirmed HELD UI and untouched fixed slots, but zero worker phase/refusal evidence.',flush=True)
        else:
            raise AssertionError('previous publisher unexpectedly passed new phase validator')
    else:
        require_controlled_trace(trace)
    force_fresh()
    # Stop before removal, then independently recheck precisely the injected byte,
    # its unchanged inode and the rest of the immutable baseline. No glob cleanup.
    stopped=disk_snapshot(g,db,peer,decoy=True)
    assert stopped==disk, (stopped,disk)
    adb('rm',stage)
    assert disk_snapshot(g,db,peer)==before
    print('CONTROLLED REFUSAL: exact decoy removed after stop; original target, owner, SQLite and installed sentinels unchanged.',flush=True)

def absent(path):
    assert adb("test", "-e", path, check=False).returncode == 1, path


def read(path, expected):
    actual = prior.read(path)
    assert actual == expected, (path, len(actual), hashlib.sha256(actual).hexdigest())
    return actual


def inode(path):
    # Read identity independently of any app receipt or panel state. Never follow a UI-reported path.
    desc = adb("stat", "-c", "%d:%i:%s:%h", path).stdout.strip()
    assert re.fullmatch(r"[0-9]+:[0-9]+:[0-9]+:[0-9]+", desc), (path, desc)
    device, ino, size, count = map(int, desc.split(":"))
    assert size == TOTAL and ino > 0 and count > 0, (path, desc)
    return device, ino, count


def check_bytes(label, path, expected):
    read(path, expected)
    identity = inode(path)
    print(label, "bytes", len(expected), "sha", hashlib.sha256(expected).hexdigest(),
          "device:inode:links", identity, flush=True)
    return identity


def prove_owner(g, peer, db, settled=False):
    assert peer.requests == [FIRST], peer.requests
    assert peer.offered == [(0,0,TOTAL)], peer.offered
    archive = DIR+"/owner-settled-"+g
    if settled:
        absent(MARKER)
        read(archive, journey.marker_expected(g))
    else:
        read(MARKER, journey.marker_expected(g))
        absent(archive)
    # Verify exact immutable database bytes, not just full-size file existence/count.
    read("no_backup/studio-model-job-"+g+"/chunks.sqlite", db)
    journey.unchanged_installed()


def force_fresh():
    # Stop only this disposable package before outside-app mutation; never clear app data.
    cold.adb("shell", "am", "force-stop", cold.PACKAGE)
    cold.wait_for("no target running for fault mutation",lambda:not cold.package_pids(),20)


def restore_first_byte(path):
    # Restore precisely the one deliberately corrupted fixture byte, on its existing inode.
    r = subprocess.run(["adb","shell","-T","run-as",cold.PACKAGE,
                        "dd","of="+path,"bs=1","count=1","conv=notrunc"],
                       input=BODY[:1],stdout=subprocess.PIPE,stderr=subprocess.PIPE,timeout=15)
    assert r.returncode == 0, r.stderr


def restore_target(anchor):
    adb("rm",TARGET)
    adb("ln",anchor,TARGET)


def run_live_kill(g, stage, anchor, old_inode, peer, db, seen, before):
    proc = subprocess.Popen(journey.command("publicationWaitForRenameKill"),
                            stdout=subprocess.PIPE,stderr=subprocess.STDOUT,text=True)
    try:
        def ack():
            if proc.poll() is not None:
                raise AssertionError("Publish ended before acknowledged live pre-rename wait: "+proc.communicate(timeout=5)[0])
            r = adb("cat",journey.ACK,check=False)
            m = re.fullmatch(r"([1-9][0-9]*) ([a-f0-9-]{36})", r.stdout.strip())
            if r.returncode != 0 or not m or m[1] in seen or m[2]!=g:
                return None
            return m[1] if cold.package_pids()==[m[1]] else None
        pid = cold.wait_for("actual Publish UI waiting before rename",ack,75)
        first_stage = check_bytes("LIVE verified candidate",stage,BODY)
        assert check_bytes("LIVE verified anchor",anchor,BODY)==first_stage
        assert first_stage[:2]!=old_inode[:2] and first_stage[2]==2
        assert check_bytes("LIVE old target",TARGET,OLD)==old_inode
        prove_owner(g,peer,db)
        assert proc.poll() is None and cold.package_pids()==[pid]
        adb("kill","-9",pid)
        cold.wait_for("acknowledged publication PID gone",lambda:pid not in cold.package_pids(),20)
        output = proc.communicate(timeout=30)[0]
        print("LITERAL SIGKILL before rename",pid,g,output,flush=True)
        assert re.search(r"shortMsg\s*=\s*Process crashed",output,re.I)
        assert not re.search(r"^OK \(",output,re.M)
        seen.add(pid)
        return first_stage
    except BaseException:
        try:
            report_witness("UNEXPECTED_PUBLISH_FAILURE",g,db,peer,seen,before)
        except Exception as exc:
            print("PUBLICATION-WITNESS failed",type(exc).__name__,flush=True)
        raise
    finally:
        if proc.poll() is None:
            proc.terminate()
            try: proc.communicate(timeout=10)
            except subprocess.TimeoutExpired:
                proc.kill(); proc.communicate(timeout=10)


def preflight():
    # Exact public branch guard inherited from the prepared workflow. No real device or URL.
    guard(os.environ)
    assert os.getenv("GITHUB_REF")=="refs/heads/qa/pipeline-publish-phase-witness"
    devices = subprocess.check_output(["adb","devices"],text=True,timeout=10)
    assert len(re.findall(r"^emulator-\d+\s+device$",devices,re.M))==1
    assert len([line for line in devices.splitlines()[1:] if line.strip()])==1
    assert any(cold.adb("shell","getprop",k).stdout.strip()=="1" for k in ("ro.boot.qemu","ro.kernel.qemu"))
    assert cold.adb("shell","getprop","ro.build.version.sdk").stdout.strip()=="35"
    assert cold.adb("shell","getprop","ro.product.cpu.abi").stdout.strip()=="x86_64"
    assert hashlib.sha256(BODY).hexdigest()==PIN


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--baseline",action="store_true")
    args = parser.parse_args()
    preflight(); journey.reset()
    with Peer([Response(0,TOTAL)]) as peer,prior.reverse(37372,peer.server.server_port):
        journey.run("publicationOriginalVerifies")
        original_pid,g = prior.read(journey.ACK).decode("ascii").split()
        assert re.fullmatch(r"[1-9][0-9]*",original_pid) and str(uuid.UUID(g))==g
        seen = {original_pid}
        stage = DIR+"/candidate-"+g+".part"
        anchor = DIR+"/candidate-"+g+".anchor"
        settled_record = DIR+"/owner-settled-"+g
        old_inode = check_bytes("ORIGINAL verified same-size sentinel",TARGET,OLD)
        assert old_inode[2]==1
        absent(stage); absent(anchor); absent(settled_record)
        db = journey.snapshot(g,TOTAL,TOTAL).blob
        prove_owner(g,peer,db)
        before = clean_slot(disk_snapshot(g,db,peer))
        controlled_refusal(g,stage,peer,db,seen,before,baseline=args.baseline)
        if args.baseline:
            return
        stage_inode = run_live_kill(g,stage,anchor,old_inode,peer,db,seen,before)
        assert check_bytes("AFTER SIGKILL old target",TARGET,OLD)==old_inode
        assert check_bytes("AFTER SIGKILL candidate",stage,BODY)==stage_inode
        prove_owner(g,peer,db)
        journey.run("publicationColdStaged")
        journey.unique_cold_pid(seen)
        assert check_bytes("COLD no auto-rename",TARGET,OLD)==old_inode
        assert check_bytes("COLD same candidate",stage,BODY)==stage_inode
        assert inode(anchor)==stage_inode; prove_owner(g,peer,db)

        # A stale generation's extra candidate is neither adopted nor removed.
        force_fresh()
        decoy = DIR+"/candidate-"+str(uuid.uuid4())+".part"
        adb("cp",TARGET,decoy)
        decoy_inode = check_bytes("STALE extra candidate",decoy,OLD)
        journey.run("publicationColdHeld")
        journey.unique_cold_pid(seen)
        assert check_bytes("STALE refused intact",decoy,OLD)==decoy_inode
        assert check_bytes("STALE old target",TARGET,OLD)==old_inode
        assert inode(stage)==inode(anchor)==stage_inode; prove_owner(g,peer,db)
        force_fresh(); adb("rm",decoy); absent(decoy)

        # Valid cold panel, then fault immediately BEFORE actual explicit Publish tap.
        journey.run("publicationBadCandidateRefusesPublish")
        journey.unique_cold_pid(seen)
        assert check_bytes("CORRUPT same-size candidate refused",stage,WRONG_BODY)==stage_inode
        assert check_bytes("CORRUPT linked candidate refused",anchor,WRONG_BODY)==stage_inode
        assert check_bytes("CORRUPT retained target",TARGET,OLD)==old_inode
        prove_owner(g,peer,db)
        force_fresh(); restore_first_byte(stage)
        assert check_bytes("Exact repair of disposable fault byte only",stage,BODY)==stage_inode

        # Same verified staged inode, explicit recovery Publish: atomically replaces target.
        journey.run("publicationResumeExplicitly")
        journey.unique_cold_pid(seen)
        absent(stage)
        assert check_bytes("Published target from same candidate inode",TARGET,BODY)==stage_inode
        assert inode(anchor)==stage_inode; assert old_inode[:2]!=stage_inode[:2]
        prove_owner(g,peer,db)
        journey.run("publicationColdPublished")
        journey.unique_cold_pid(seen)
        absent(stage)
        assert check_bytes("COLD no duplicate publication",TARGET,BODY)==stage_inode
        assert inode(anchor)==stage_inode; prove_owner(g,peer,db)

        # Valid published UI then replaced destination immediately before real Settle tap.
        journey.run("publicationBadDestinationRefusesSettlement")
        journey.unique_cold_pid(seen)
        wrong_inode = check_bytes("WRONG same-size destination refused",TARGET,OLD)
        assert wrong_inode[:2]!=stage_inode[:2]
        assert check_bytes("Verified content retained at anchor",anchor,BODY)==(*stage_inode[:2],1)
        absent(stage)
        prove_owner(g,peer,db)
        force_fresh(); restore_target(anchor)
        assert check_bytes("Restored exact published inode",TARGET,BODY)==stage_inode

        journey.run("publicationSettleExplicitly")
        journey.unique_cold_pid(seen)
        absent(stage)
        assert check_bytes("Settled exact target",TARGET,BODY)==stage_inode
        assert inode(anchor)==stage_inode; prove_owner(g,peer,db,settled=True)
        journey.run("publicationColdSettled")
        journey.unique_cold_pid(seen)
        assert check_bytes("COLD settled no duplicate publish",TARGET,BODY)==stage_inode
        absent(stage); prove_owner(g,peer,db,settled=True)

        # No release marker exists now; wrong same-size target must not show settled.
        force_fresh(); adb("rm",TARGET); adb("cp",anchor,TARGET)
        # Wrong byte on a separate inode, preserving the pinned anchor exactly.
        r = subprocess.run(["adb","shell","-T","run-as",cold.PACKAGE,
                            "dd","of="+TARGET,"bs=1","count=1","conv=notrunc"],
                           input=WRONG_BODY[:1],stdout=subprocess.PIPE,stderr=subprocess.PIPE,timeout=15)
        assert r.returncode == 0, r.stderr
        journey.run("publicationColdHeld")
        journey.unique_cold_pid(seen)
        assert check_bytes("Post-settlement wrong target refused",TARGET,WRONG_BODY)[:2]!=stage_inode[:2]
        assert check_bytes("Anchor retained pinned content",anchor,BODY)==(*stage_inode[:2],1)
        prove_owner(g,peer,db,settled=True)
        force_fresh(); restore_target(anchor)
        journey.run("publicationColdSettled")
        journey.unique_cold_pid(seen)
        assert check_bytes("Restored and independently confirmed settled target",TARGET,BODY)==stage_inode
        absent(stage); prove_owner(g,peer,db,settled=True)
        print("Publication proof: 1 actual GET, independently pinned equal-size replacement, one intentional SIGKILL before rename, stale/corrupt refusals, explicit settlement only, no cold GET or duplicate publication. Ordinary test passes=11; intentional kill=1.",flush=True)


if __name__=="__main__":
    main()
