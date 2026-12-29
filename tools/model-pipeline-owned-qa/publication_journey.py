#!/usr/bin/env python3
"""Independent readback of atomic replacement of one synthetic private slot; emulator only."""
import argparse
import hashlib
import os
import re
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


def run_live_kill(g, stage, anchor, old_inode, peer, db, seen):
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
    finally:
        if proc.poll() is None:
            proc.terminate()
            try: proc.communicate(timeout=10)
            except subprocess.TimeoutExpired:
                proc.kill(); proc.communicate(timeout=10)


def preflight():
    # Exact public branch guard inherited from the prepared workflow. No real device or URL.
    guard(os.environ)
    assert os.getenv("GITHUB_REF")=="refs/heads/qa/pipeline-atomic-fixture-publication"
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
        if args.baseline:
            # The actual previous worker completed one ordinary GET and verified SQLite.
            # Same test APK now finds only the real old Verified screen, missing Publish.
            journey.run("publicationMissingActionBaseline",baseline="Publish QA fixture")
            journey.unique_cold_pid(seen)
            assert check_bytes("RED old sentinel",TARGET,OLD)==old_inode
            absent(stage); absent(anchor); prove_owner(g,peer,db)
            return
        stage_inode = run_live_kill(g,stage,anchor,old_inode,peer,db,seen)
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
