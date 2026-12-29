#!/usr/bin/env python3
"""Real disposable Pipeline reader proof. Every hash and inode is independently
matched to the corresponding private object; barrier release is never a UI action.
"""
import hashlib
import re
import subprocess
from typing import NamedTuple

import journey as j


class Receipt(NamedTuple):
    pid: str
    state: str
    device: int
    inode: int
    size: int
    consumed: int
    digest: str


def parse_receipt(raw):
    refused = re.fullmatch(rb"([1-9][0-9]*) REFUSED\n", raw)
    if refused:
        return Receipt(refused[1].decode(), "REFUSED", 0, 0, 0, 0, "")
    m = re.fullmatch(rb"([1-9][0-9]*) (HOLD|DONE) (0|[1-9][0-9]*) ([1-9][0-9]*) ([1-9][0-9]*) ([1-9][0-9]*) ([a-f0-9]{64})\n", raw)
    assert m, "malformed reader receipt"
    return Receipt(m[1].decode(), m[2].decode(), *map(int, m.groups()[2:6]), m[7].decode())


def assert_receipt(raw, pid, state, body=None):
    """No hashes/identities are trusted from the reader itself."""
    seen = parse_receipt(raw)
    assert seen.pid == pid and seen.state == state, seen
    if state == "REFUSED":
        assert body is None
        return seen
    assert body is not None and len(body.body) == j.TOTAL
    count = j.PREFIX if state == "HOLD" else j.TOTAL
    assert (seen.device, seen.inode, seen.size, seen.consumed) == (
        body.identity[1], body.identity[2], body.identity[3], count), seen
    assert seen.digest == hashlib.sha256(body.body[:count]).hexdigest(), seen
    return seen


def receipt(lane, pid, state, body=None):
    assert lane in ("A", "B")
    data = j.record("files/qa-active-reader-"+lane, cap=512).body
    seen = assert_receipt(data, pid, state, body)
    print("READER", lane, seen, flush=True)
    return seen


def no_current_receipt(lane, pid):
    p = "files/qa-active-reader-"+lane
    if j.adb("test", "-e", p, check=False).returncode == 0:
        assert parse_receipt(j.record(p, cap=512).body).pid != pid, "premature reader"


def readback_inventory():
    return {name: j.record(j.DIR+"/"+name) for name in j.entries(j.DIR)}


def reader_case(case, boundaries, seen, *, kill=False, condition=None, failure=None, alternatives=None):
    """Require a unique real UI PID, matching witness file and precise driver
    acknowledgment at every stage, with process still alive at observation."""
    command = j.pipeline.command(case)
    if condition is not None:
        command[5:5] = ["-e", "readerCondition", condition]
    proc = subprocess.Popen(command, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)
    pid = None
    try:
        for name, observe in boundaries:
            def ack():
                if proc.poll() is not None:
                    raise AssertionError("reader test exited before live boundary "+name+": "+proc.communicate(timeout=5)[0])
                r = j.adb("cat", "files/qa-reader-barrier-"+name, check=False, timeout=4)
                if r.returncode != 0:
                    alt=(alternatives or {}).get(name)
                    if alt:
                        alternate,inspect=alt
                        row=j.adb("cat","files/qa-reader-barrier-"+alternate,check=False,timeout=4)
                        if row.returncode==0:
                            observed=row.stdout.strip()
                            assert re.fullmatch(r"[1-9][0-9]*",observed) and observed==pid and observed not in seen
                            assert j.cold.package_pids()==[observed] and proc.poll() is None
                            try:
                                inspect(observed)
                                assert j.cold.package_pids()==[observed] and proc.poll() is None
                                print("INDEPENDENT LIVE FAILURE BOUNDARY",alternate,"pid",observed,flush=True)
                            finally:
                                release="files/qa-reader-release-"+alternate
                                j.absent(release);j.adb("touch",release,timeout=5)
                            # Preserve the original failing assertion, not a green diagnostic.
                            actual=proc.communicate(timeout=30)[0]
                            raise AssertionError("instrumentation refused or timed out after live readback "+alternate+": "+actual)
                    return None
                candidate = r.stdout.strip()
                if not re.fullmatch(r"[1-9][0-9]*", candidate):
                    return None
                assert candidate not in seen and (pid is None or candidate == pid)
                return candidate if j.cold.package_pids() == [candidate] else None
            pid = j.cold.wait_for("actual Pipeline reader boundary "+name, ack, 100)
            observe(pid)
            assert proc.poll() is None and j.cold.package_pids() == [pid]
            print("INDEPENDENT BOUNDARY", name, "pid", pid, flush=True)
            if not kill:
                path = "files/qa-reader-release-"+name
                j.absent(path)
                j.adb("touch", path, timeout=5)
        assert pid is not None
        seen.add(pid)
        if kill:
            assert len(boundaries) == 1
            j.adb("kill", "-9", pid)
            j.cold.wait_for("reader process gone", lambda: pid not in j.cold.package_pids(), 20)
            out = proc.communicate(timeout=30)[0]
            assert re.search(r"shortMsg\s*=\s*Process crashed", out, re.I)
            assert not re.search(r"^OK \(", out, re.M)
            print("LITERAL READER SIGKILL", case, pid, out, flush=True)
        else:
            out = proc.communicate(timeout=45)[0]
            j.pipeline.verdict(case, out, proc.returncode)
        return pid
    except Exception as err:
        if failure is not None: failure(case,err)
        raise
    finally:
        if proc.poll() is None:
            proc.terminate()
            try:
                proc.communicate(timeout=10)
            except subprocess.TimeoutExpired:
                proc.kill(); proc.communicate(timeout=10)


def poisoned_cold_reads(job, peer, db, seen, expect_stage):
    """A cold reader must fail closed both for unknown inventory and an invalid
    active pointer, not fall back to the legacy copy or auto-adopt a new object.
    Only the independent test driver removes/restores its own control objects."""
    j.quiet_stop()
    decoy = j.DIR+"/qa-unowned-reader-decoy"
    j.absent(decoy); j.adb("touch", decoy)

    def refused(condition):
        before = readback_inventory()
        def observe(pid):
            receipt("A", pid, "REFUSED")
            receipt("B", pid, "REFUSED")
            assert readback_inventory() == before
            j.owner_and_wire(job, db, peer)
        reader_case("readerColdHeld", [("cold-held-"+condition, observe)], seen, condition=condition)
        j.quiet_stop()
        assert readback_inventory() == before

    refused("unknown")
    j.adb("rm", decoy); j.absent(decoy)
    expect_stage()
    active = j.DIR+"/active"
    backup = "files/qa-reader-pointer-control-backup"
    j.absent(backup)
    expected = j.record(active)
    j.adb("mv", active, backup)
    assert j.record(backup) == expected
    # Sealed regular, but definitely not a canonical registered active pointer.
    j.adb("touch", active); j.adb("chmod", "400", active)
    invalid = j.exact_record(active, b"")
    refused("pointer")
    assert j.record(active) == invalid and j.record(backup) == expected
    j.adb("rm", active); j.adb("mv", backup, active)
    j.absent(backup)
    assert j.record(active) == expected
    expect_stage()


def orientation(old, fresh, settle_live):
    j.pipeline.reset()
    with j.Peer([j.Response(0,j.PREFIX,"hold"),j.Response(j.PREFIX,j.TOTAL-j.PREFIX)]) as peer, j.prior.reverse(37372,peer.server.server_port):
        job, checkpoint, pid = j.pipeline.pause(peer,j.PREFIX,j.PREFIX)
        seen = {pid}
        legacy = j.legacy_snapshot()
        oldref, base, initial = j.base_snapshot()
        old_body = base[j.path_for(oldref)]
        assert old_body.identity[1:3] != legacy["legacy.bin"].identity[1:3]
        j.pipeline.run("coldPausedNoAutoResume",j.PREFIX)
        j.pipeline.unique_cold_pid(seen)
        j.pipeline.retained(peer,job,checkpoint,[j.FIRST],j.PREFIX,j.PREFIX)
        j.pipeline.run("exactRangeVerifies",j.PREFIX)
        j.pipeline.unique_cold_pid(seen)
        db = j.pipeline.snapshot(job,j.TOTAL,j.PREFIX)
        j.advanced(checkpoint,db,j.PREFIX,j.TOTAL)
        j.owner_and_wire(job,db,peer)
        assert j.base_snapshot() == (oldref,base,initial) and j.legacy_snapshot() == legacy
        stage = None

        def phase(which):
            nonlocal stage
            result = j.phases(job,oldref,base,initial,which,stage)
            if which == "staged":
                if stage is not None:
                    assert result == stage
                stage = result
            assert j.legacy_snapshot() == legacy
            j.owner_and_wire(job,db,peer,which=="settled")
            return result

        if settle_live:
            staged = j.kill_phase("generationPrePointerKill",job,seen,lambda:phase("staged"))
            assert stage == staged
            def staged_read(pid):
                receipt("A",pid,"HOLD", old_body)
                phase("staged")
            reader_case("readerColdStaged",[("cold-staged-reader",staged_read)],seen,kill=True)
            phase("staged")
            poisoned_cold_reads(job, peer, db, seen, lambda: phase("staged"))

        def before(pid):
            receipt(old,pid,"HOLD",old_body)
            no_current_receipt(fresh,pid)
            if stage is None:
                assert j.base_snapshot() == (oldref,base,initial)
                assert j.legacy_snapshot() == legacy
                j.owner_and_wire(job,db,peer)
            else:
                phase("staged")

        def candidate(pid):
            receipt(old,pid,"HOLD",old_body)
            no_current_receipt(fresh,pid)
            phase("staged")

        def committed(pid):
            receipt(old,pid,"HOLD",old_body)
            no_current_receipt(fresh,pid)
            phase("published")

        def both(pid, which, a, b):
            phase(which)
            receipt(old,pid,a,old_body)
            assert stage is not None
            receipt(fresh,pid,b,stage[1])

        boundaries = [("old-held",before)]
        if not settle_live:
            boundaries.append(("candidate",candidate))
        boundaries += [("committed",committed), ("both-held",lambda pid:both(pid,"published","HOLD","HOLD"))]
        final_phase = "settled" if settle_live else "published"
        if settle_live:
            boundaries.append(("settled-both-held",lambda pid:both(pid,final_phase,"HOLD","HOLD")))
        boundaries += [
            ("first-done",lambda pid:both(pid,final_phase,"DONE" if settle_live else "HOLD","HOLD" if settle_live else "DONE")),
            ("both-done",lambda pid:both(pid,final_phase,"DONE","DONE")),
        ]
        reader_case("readerLiveSwitchOld"+old,boundaries,seen)
        phase(final_phase)

        if not settle_live:
            # Kill with a real, new-generation reader at HOLD and the external
            # owner still committed. Cold reopening must not settle or download.
            def committed_read(pid):
                phase("published")
                receipt("A",pid,"HOLD",stage[1])
            reader_case("readerColdCommitted",[("cold-committed-reader",committed_read)],seen,kill=True)
            phase("published")
            j.pipeline.run("generationSettleExplicitly")
            j.pipeline.unique_cold_pid(seen)
            phase("settled")

        def cold_settled(pid, state):
            phase("settled")
            receipt("A",pid,state,stage[1])
            no_current_receipt("B",pid)

        reader_case("readerColdSettled", [
            ("cold-settled-held",lambda pid:cold_settled(pid,"HOLD")),
            ("cold-settled-done",lambda pid:cold_settled(pid,"DONE")),
        ], seen)
        phase("settled")
        print("ORIENTATION",old,"old fd",old_body.identity[1:3],fresh,"new fd",stage[1].identity[1:3],
              "old first" if settle_live else "new first",
              "exact bodies; two GETs only; terminal SQLite, legacy and both immutable objects unchanged; PIDs",sorted(seen),flush=True)


def main():
    from reader_preflight import source
    source()
    devices = subprocess.check_output(["adb","devices"],text=True,timeout=10)
    assert [line for line in devices.splitlines()[1:] if line.strip()] == ["emulator-5554\tdevice"]
    assert any(j.cold.adb("shell","getprop",k).stdout.strip()=="1" for k in ("ro.boot.qemu","ro.kernel.qemu"))
    assert j.cold.adb("shell","getprop","ro.build.version.sdk").stdout.strip()=="35"
    assert j.cold.adb("shell","getprop","ro.product.cpu.abi").stdout.strip()=="x86_64"
    orientation("A","B",True)
    orientation("B","A",False)
    print("FINAL: two live switch/release orders, settled live leases, staged and committed killed held readers, unknown and invalid-pointer cold refusals, cold-settled readbacks; four expected GETs in two fresh isolated journeys", flush=True)


if __name__ == "__main__":
    main()
