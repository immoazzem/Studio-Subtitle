"""Host acceptance of the disposable Activity/Pipeline auto-watcher snapshots.

The snapshots are assertions emitted by instrumentation from actual UI and
ViewModel state, not proof of file bytes or provider ownership by themselves.
The host must separately verify literal default-process death, the exact
retired-owner evidence, same live row/journal/stage via successor_oracle and
one independent HTTP connection. No ordinary application route is changed.
"""
import json
import math
import re
import uuid

import stage_oracle as stage

LABEL='Downloading '+stage.NAME.removesuffix('.bin')
VERIFY='Verifying '+stage.NAME.removesuffix('.bin')
READY=stage.NAME.removesuffix('.bin')+' is ready'
CHECKING='Checking model downloads'
MAX_PROGRESS=stage.OFFER/stage.TOTAL
_PID=re.compile(r'[1-9][0-9]{0,18}')
_FLOAT=re.compile(r'(?:0|[1-9][0-9]*)(?:\.[0-9]+)?(?:[Ee][+-]?[0-9]+)?')


def _pid(n):
    assert type(n) in (int,str) and _PID.fullmatch(str(n)), ('invalid UI PID',n)
    return str(n)


def _token(token):
    assert type(token) is str, 'missing exact issued token'
    try: canonical=str(uuid.UUID(token))
    except ValueError as e: raise AssertionError('invalid stage token') from e
    assert token==canonical, 'noncanonical stage token'
    return token


def _map(value):
    assert type(value) is dict and all(type(k) is str and type(v) is str for k,v in value.items()), 'expected a snapshot of exact string fields'
    return value


def parse_snapshot(raw):
    """Optional strict JSON parser for a raw single host-read instrumentation mark."""
    assert type(raw) is str and 0<len(raw)<=4096, 'missing or unbounded UI snapshot'
    def unique(pairs):
        obj={}
        for k,v in pairs:
            assert k not in obj, ('duplicate UI snapshot field',k)
            obj[k]=v
        return obj
    try:
        result=json.loads(raw,object_pairs_hook=unique)
    except (ValueError,TypeError) as e:
        raise AssertionError('invalid UI snapshot JSON') from e
    return _map(result)


def verify_live(before,observing,*,old_pid,new_pid,rowid,token):
    """Validate the before-Activity and live Pipeline markers prior to HTTP release.

    The expected positive ID and canonical stage token come independently from
    the unchanged three-key provider journal, not from the snapshots themselves.
    Progress is the actual finite watcher state fraction while only the fixed
    prefix is offered, not inferred bytes. Refusal strings mean the actual
    candidate competing observer and stale writer were attempted and rejected.
    Returns (rowid, token) for convenient binding to the successor evidence.
    """
    old,new=_pid(old_pid),_pid(new_pid)
    assert old!=new, 'cold Activity did not start in a distinct process'
    assert type(rowid) is int and rowid>0, 'missing positive original provider row ID'
    _token(token)
    before,observing=map(_map,(before,observing))
    assert before=={'pid':new,'phase':'cold-before-ui','watcher':'absent'}, ('not an uninitialized pre-Activity watcher',before)
    expected={'pid':new,'phase':'pipeline-auto','row':str(rowid),'token':token,'label':LABEL,
              'stop':'visible','competitor':'held','stale_owner':'held'}
    assert set(observing)==set(expected)|{'progress'}, ('missing or added observing fields',observing)
    assert all(observing[k]==v for k,v in expected.items()), ('unqualified actual Pipeline observer or competing refusal',observing)
    raw=observing['progress']
    assert 0<len(raw)<=32 and _FLOAT.fullmatch(raw), ('invalid watcher progress',raw)
    progress=float(raw)
    assert math.isfinite(progress) and 0<progress<=MAX_PROGRESS, ('progress inconsistent with held prefix',progress)
    return rowid,token


def verify_ui(before,observing,after,*,old_pid,new_pid,rowid,token):
    """Requalify live markers and the successful settled UI snapshot."""
    result=verify_live(before,observing,old_pid=old_pid,new_pid=new_pid,rowid=rowid,token=token)
    assert _map(after)=={'pid':_pid(new_pid),'phase':'pipeline-settled','downloading':'false','error':'none','ready_label':READY}, ('not a successful watcher settlement',after)
    return result


def verify_job_trace(labels):
    """Optional additional check on actual ordered ViewModel state.jobTrace labels.

    A ready marker alone cannot establish a complete observed transfer. Require
    the cold automatic check, Downloading, Verifying and exactly one ready event,
    with no failed or Stop settlement. Final product info may differ depending
    on the previously retired detector's intentionally unavailable authority.
    """
    assert type(labels) in (list,tuple) and 4<=len(labels)<=32
    assert all(type(x) is str and x for x in labels)
    assert labels[0]==CHECKING and labels.count(CHECKING)==1, 'not automatic cold check'
    assert labels.count(VERIFY)==1 and labels.count(READY)==1, 'missing or duplicate verification or ready event'
    vi,ri=labels.index(VERIFY),labels.index(READY)
    assert vi>1 and ri==vi+1 and LABEL in labels[1:vi], 'wrong actual watcher stage order'
    assert not any(x==LABEL for x in labels[vi:]), 'download resumed after terminal verification'
    assert not any(x.startswith(('Stopped:', 'Download incomplete', 'Stopping', 'Finishing your previous Stop', 'Download tracking stopped')) for x in labels), 'failed or stopped watcher'
