"""Independent continuity gate for a single held successor DownloadManager row.

The caller must derive both journal snapshots from disk and both Evidence
objects from the retained stage_oracle parser, passing the exact positive row
ID and canonical stage token from the journal to that parser. This module then
compares those observations across an explicit default/UI process death and
cold watcher. It does not infer actual bytes from DownloadManager counters or
from a preallocated .part length.
"""
import hashlib
import re
import uuid

import stage_oracle as stage

HELD_SHA = hashlib.sha256(b'R' * stage.OFFER + b'\x00' * (stage.TOTAL-stage.OFFER)).hexdigest()
_JOURNAL_KEYS = {stage.NAME, 'stage:'+stage.NAME, 'request-source:'+stage.NAME}
_SHA = re.compile(r'[a-f0-9]{64}')
_POS_PID = re.compile(r'[1-9][0-9]{0,18}')


def _positive(n):
    return type(n) is int and n > 0


def _pid(n):
    assert type(n) in (int,str) and _POS_PID.fullmatch(str(n)), ('invalid process ID', n)
    return int(n)


def _identity(ident):
    assert type(ident) is tuple and len(ident)==2 and all(_positive(x) for x in ident), ('invalid file identity', ident)
    return ident


def _digest(raw):
    # The host's existing sha helper returns bytes; permit the same canonical
    # lowercase hexadecimal representation in either ASCII bytes or text.
    if type(raw) is bytes:
        try: raw=raw.decode('ascii')
        except UnicodeError as exc: raise AssertionError('invalid journal hash') from exc
    assert type(raw) is str and _SHA.fullmatch(raw), ('invalid journal hash',raw)
    return raw


def _checked_journal(snapshot):
    assert type(snapshot) is tuple and len(snapshot)==2, 'missing independent journal snapshot'
    values, stamp = snapshot
    assert type(values) is dict and set(values)==_JOURNAL_KEYS, ('unexpected successor journal entries',values)
    row=values[stage.NAME]
    token=values['stage:'+stage.NAME]
    assert _positive(row), ('nonpositive or noninteger successor row ID',row)
    assert type(token) is str, ('missing stage token',token)
    try: canonical=str(uuid.UUID(token))
    except ValueError as exc: raise AssertionError(('invalid stage token',token)) from exc
    assert canonical==token, ('noncanonical stage token',token)
    assert values['request-source:'+stage.NAME]==stage.URL, 'wrong successor request source'
    # A blob digest alone verifies exact serialized journal bytes. Prefer an
    # independently captured inode plus that digest, detecting replacement too.
    if type(stamp) is tuple:
        assert len(stamp)==3, 'expected journal (device, inode, blob SHA-256)'
        stamp=(*_identity(stamp[:2]),_digest(stamp[2]))
    else:
        stamp=_digest(stamp)
    return row,token,stamp


def _actors(evidence,excluded):
    assert type(evidence) is stage.Evidence
    assert _positive(evidence.process) and _positive(evidence.reader)
    assert evidence.process != evidence.reader, 'receiver and native reader are one process'
    assert evidence.process not in excluded and evidence.reader not in excluded, 'observer is not independent of the UI process'


def _held(evidence,excluded):
    _actors(evidence,excluded)
    _identity(evidence.identity)
    assert type(evidence.size) is int and evidence.size==stage.TOTAL, 'stage is not the same bounded 4 MiB preallocation'
    assert type(evidence.prefix) is int and evidence.prefix==stage.OFFER, 'actual independently read prefix differs from offered bytes'
    assert _positive(evidence.count) and evidence.count<=stage.OFFER, 'invalid real DownloadManager progress'
    assert evidence.digest==HELD_SHA, 'stage is not the exact offered R prefix followed by zero tail'


def _ui(old_pid,new_pid):
    old=_pid(old_pid)
    if new_pid is None: return {old}
    new=_pid(new_pid)
    assert old!=new, 'cold watcher did not run in a different UI process'
    return {old,new}


def same_held(initial,later,*,before_journal,after_journal,old_pid,new_pid=None):
    """Verify held-source continuity; return (exact original row ID, token).

    new_pid=None supports the observation while no default process exists; the
    caller must positively establish that absence/literal SIGKILL separately.
    The subsequent cold observation supplies the distinct restarted default PID.
    """
    excluded=_ui(old_pid,new_pid)
    _held(initial,excluded)
    _held(later,excluded)
    assert later.reader not in {initial.reader,initial.process} and later.process!=initial.reader, 'observer reused an earlier native reader PID'
    assert initial.identity==later.identity, 'successor stage inode changed across process death'
    assert later.count>=initial.count, 'real provider progress decreased on cold observation'
    first=_checked_journal(before_journal)
    second=_checked_journal(after_journal)
    assert before_journal[0] is not after_journal[0], 'journal evidence reuses same snapshot object'
    assert first==second and before_journal[0]==after_journal[0], 'successor row/token/request journal changed across process death'
    return first[:2]


def same_final(held,final,*,old_pid,new_pid):
    """Require exact full readback of the same staged inode and no provider row."""
    assert new_pid is not None, 'cold watcher PID required before final publication proof'
    excluded=_ui(old_pid,new_pid)
    _held(held,excluded)
    _actors(final,excluded)
    _identity(final.identity)
    assert final.reader not in {held.reader,held.process} and final.process!=held.reader, 'final read reused the earlier native reader PID'
    assert type(final.size) is int and type(final.prefix) is int and final.size==final.prefix==stage.TOTAL
    assert type(final.count) is int and final.count==0, 'provider row still present at final readback'
    stage.same_install(held,final)


def verify_peer(connections,gets,offered,*,complete=False):
    """The independent peer, not Android, counts every accepted connection.

    Before release exactly OFFER bytes were physically offered in one GET on
    one connection; after release TOTAL bytes on that same HTTP request. The
    caller must still establish actual same-socket continuity and no Range GET.
    """
    assert type(complete) is bool
    assert all(type(x) is int for x in (connections,gets,offered)), 'missing independent HTTP counters'
    assert (connections,gets)==(1,1), 'successor connection or GET was duplicated'
    assert offered==(stage.TOTAL if complete else stage.OFFER), 'unexpected actual peer offer extent'
