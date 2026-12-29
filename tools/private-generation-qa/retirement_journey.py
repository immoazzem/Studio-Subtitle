#!/usr/bin/env python3
"""Observe the real, disposable Pipeline retirement independently of app receipts.
The sole user operation is the visible Retire button; host barriers are readback
and forced process death only. No automatic continuation is ever authorized.
"""
import re
import subprocess
import stat
from contextlib import nullcontext

import journey as j
import reader_journey as r
from retirement_preflight import source

STATUS = "files/qa-retire-result"
ARM = "files/qa-retire-arm"
MARKER = {"INTENT": "retire.intent", "UNLINKED": "retire.intent", "RETIRED": "retired"}


def status(body, pid, state):
    m = re.fullmatch(rb"([1-9][0-9]*) (BUSY|REFUSED|INTENT|UNLINKED|RETIRED)\n",body)
    assert m and m[1].decode()==pid and m[2].decode()==state, (body,pid,state)


def retire_body(job, oldref, newref):
    return b"PG-RETIRE-1\n"+job.encode("ascii")+b"\n"+oldref+newref


def exact_retirement(job, oldref, stage, before, phase, witness=None):
    oldname, newname = j.path_for(oldref), j.path_for(stage[0])
    expected = dict(before)
    original = expected.pop("retire.ready")
    if phase in ("UNLINKED", "RETIRED"):
        del expected[oldname]
    marker = MARKER[phase]
    assert j.entries(j.DIR) == set(expected)|{marker}, "retirement touched wrong inventory"
    for name, prior in expected.items():
        assert j.record(j.DIR+"/"+name) == prior, "changed immutable active/receipt/lock: "+name
    j.verify_creation(expected,oldref,phase=="INTENT")
    assert expected[newname] == stage[1]
    assert expected["active"] == stage[3]
    assert expected["settled"] == stage[2]
    if phase in ("UNLINKED", "RETIRED"):
        j.absent(j.DIR+"/"+oldname)
    seen = j.exact_record(j.DIR+"/"+marker, retire_body(job,oldref,stage[0]))
    assert stat.S_IMODE(seen.identity[0])==0o400, "unsealed retirement receipt"
    assert seen==original and seen.identity[4]==1
    j.verify_issuance(job,stage[0],expected["retire.issuance"],expected[newname],seen,marker)
    if witness is not None:
        assert seen==witness, "retirement receipt was replaced instead of atomic completion"
    return seen


def main(*, witness_factory=None, source_guard=source):
    source_guard()
    devices=subprocess.check_output(["adb","devices"], text=True, timeout=10)
    assert [l for l in devices.splitlines()[1:] if l.strip()]==["emulator-5554\tdevice"]
    assert any(j.cold.adb("shell","getprop",k).stdout.strip()=="1" for k in ("ro.boot.qemu","ro.kernel.qemu"))
    assert j.cold.adb("shell","getprop","ro.build.version.sdk").stdout.strip()=="35"
    assert j.cold.adb("shell","getprop","ro.product.cpu.abi").stdout.strip()=="x86_64"
    j.pipeline.reset()
    with j.Peer([j.Response(0,j.PREFIX,"hold"),j.Response(j.PREFIX,j.TOTAL-j.PREFIX)]) as peer, j.prior.reverse(37372,peer.server.server_port), (witness_factory(peer) if witness_factory else nullcontext()) as diagnostic:
        failure=diagnostic.capture if diagnostic else None
        job, checkpoint, pid=j.pipeline.pause(peer,j.PREFIX,j.PREFIX)
        seen={pid}
        legacy=j.legacy_snapshot()
        oldref,base,initial=j.base_snapshot()
        old=base[j.path_for(oldref)]
        if diagnostic: diagnostic.bind(job,oldref,base,initial,legacy)
        assert old.identity[1:3]!=legacy["legacy.bin"].identity[1:3]
        j.pipeline.run("coldPausedNoAutoResume",j.PREFIX)
        j.pipeline.unique_cold_pid(seen)
        j.pipeline.retained(peer,job,checkpoint,[j.FIRST],j.PREFIX,j.PREFIX)
        j.pipeline.run("exactRangeVerifies",j.PREFIX)
        j.pipeline.unique_cold_pid(seen)
        db=j.pipeline.snapshot(job,j.TOTAL,j.PREFIX)
        j.advanced(checkpoint,db,j.PREFIX,j.TOTAL)
        assert j.base_snapshot()==(oldref,base,initial) and j.legacy_snapshot()==legacy
        if diagnostic: diagnostic.bind(job,oldref,base,initial,legacy,db)
        qualified_context=None
        def verify_staged():
            nonlocal qualified_context
            result=j.phases(job,oldref,base,initial,"staged")
            if qualified_context is None:
                pids=j.cold.package_pids();assert len(pids)==1
                qualified_context=j.capture_external_context(pids[0])
            context=j.verify_external_context(job,db,qualified_context)
            j.verify_issuance(job,result[0],result[5],result[1],result[4],context=context)
            print("EXTERNAL CONTEXT MATCH",context.decode(),flush=True)
            return result
        stage=j.kill_phase("generationPrePointerKill",job,seen,verify_staged,failure=failure)
        fresh=stage[1]
        archive=None

        def common(settled):
            nonlocal archive
            assert j.legacy_snapshot()==legacy
            j.owner_and_wire(job,db,peer,settled)
            # Same native witness identity corresponds to the live/archived owner and exact DB bytes.
            assert j.verify_external_context(job,db,qualified_context,settled)==qualified_context[2]
            if settled:
                now=j.record("no_backup/studio-private-settled-"+job)
                if archive is None: archive=now
                assert archive==now, "archive identity changed"

        def phase(which):
            assert j.phases(job,oldref,base,initial,which,stage)==stage
            common(which=="settled")

        def live(pid, old_state, new_state=None, busy=False, which="settled"):
            phase(which)
            r.receipt("A",pid,old_state,old)
            if new_state is None: r.no_current_receipt("B",pid)
            else: r.receipt("B",pid,new_state,fresh)
            if busy: status(j.record(STATUS,cap=512).body,pid,"BUSY")
            j.absent(j.DIR+"/retire.intent"); j.absent(j.DIR+"/retired")

        r.reader_case("retireLiveReaders",[
          ("retire-old-held",lambda p:live(p,"HOLD",which="staged")),
          ("retire-busy-old",lambda p:live(p,"HOLD",busy=True)),
          ("retire-both-held",lambda p:live(p,"HOLD","HOLD")),
          ("retire-busy-both",lambda p:live(p,"HOLD","HOLD",True)),
          ("retire-busy-new",lambda p:live(p,"DONE","HOLD",True)),
          ("retire-both-closed",lambda p:live(p,"DONE","DONE")),
        ],seen,failure=failure)
        phase("settled")
        settled=r.readback_inventory()
        # Neither close nor cold open has permission to reclaim old bytes.
        for tag in ("unknown","receipt","copy"):
            j.quiet_stop()
            name={"unknown":"qa-unowned-retirement-control","receipt":"retire.intent","copy":"retire.ready"}[tag]
            path=j.DIR+"/"+name
            backup="files/qa-retirement-ready-control-backup"
            if tag=="copy":
                j.absent(backup);j.adb("mv",path,backup)
                assert j.record(backup,links=1)==settled[name]
            j.absent(path)
            if tag=="unknown": j.adb("touch",path)
            else:
                wrong="00000000-0000-4000-8000-000000000001"
                assert wrong!=job
                body=retire_body(wrong,oldref,stage[0]) if tag=="receipt" else settled[name].body
                # A foreign canonical receipt, or a byte-identical ready copy on a different registered file object.
                prior=subprocess.run(["adb","shell","-T","run-as",j.cold.PACKAGE,"tee",path],
                  input=body,capture_output=True,timeout=15,check=True)
                assert prior.stdout==body and not prior.stderr
                j.adb("chmod","400",path)
            before={n:j.record(j.DIR+"/"+n, links=1 if n==name else None) for n in j.entries(j.DIR)}
            def refuse(pid):
                status(j.record(STATUS,cap=512).body,pid,"REFUSED")
                assert {n:j.record(j.DIR+"/"+n, links=1 if n==name else None) for n in j.entries(j.DIR)}==before
                common(True)
            r.reader_case("retireColdUnknownRefuses",[("retire-refused-"+tag,refuse)],seen,condition=tag,failure=failure)
            j.quiet_stop()
            assert {n:j.record(j.DIR+"/"+n, links=1 if n==name else None) for n in j.entries(j.DIR)}==before
            j.adb("rm",path);j.absent(path)
            if tag=="copy":
                assert j.record(backup,links=1)==settled[name]
                j.adb("mv",backup,path);j.absent(backup)
            assert r.readback_inventory()==settled
        marker=None
        for state in ("INTENT","UNLINKED","RETIRED"):
            def retired_phase():
                nonlocal marker
                found=exact_retirement(job,oldref,stage,settled,state,marker)
                if marker is None: marker=found
                common(True)
                return found
            def interrupted(pid):
                status(j.record(STATUS,cap=512).body,pid,state)
                j.exact_record(ARM,(state+"\n").encode("ascii"))
                retired_phase()
            r.reader_case("retireInterruptedAtBoundary",[("retire-kill-"+state,interrupted)],seen,kill=True,condition=state,failure=failure)
            retired_phase()
            prior_status=j.record(STATUS,cap=512)
            retained=r.readback_inventory()
            def cold(pid, read_state=None):
                # Result must still be the killed action's receipt, not this process's.
                assert j.record(STATUS,cap=512)==prior_status
                if read_state is None: r.no_current_receipt("A",pid)
                else: r.receipt("A",pid,read_state,fresh)
                r.no_current_receipt("B",pid)
                assert r.readback_inventory()==retained
                retired_phase()
            label="retire-cold-"+state
            r.reader_case("retireColdNoAutomaticCleanup",[(label,lambda p:cold(p)),
              (label+"-held",lambda p:cold(p,"HOLD")),(label+"-done",lambda p:cold(p,"DONE"))],seen,condition=state,failure=failure)
            retired_phase()
        print("FINAL explicit retirement: old-only, both and new-only live refusals; wrong inventory/receipt refusals; three durable retirement boundary SIGKILLs; new generation cold readers; exact two GETs and unchanged legacy, SQLite, archive, active and installed sentinels; PIDs",sorted(seen),flush=True)

if __name__=="__main__":main()
