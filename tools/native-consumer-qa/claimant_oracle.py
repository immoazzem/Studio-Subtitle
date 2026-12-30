"""Independent verifier of the disposable BoundModelJob registry trace.

The trace is diagnostic evidence of same-process ownership only. The separate
POSIX-lock probe (which checks the actual original lock inode) remains necessary.
"""
from dataclasses import dataclass
import re
import uuid

_ROLES = frozenset(('native', 'readiness', 'terminal', 'other'))
_EVENTS = frozenset(('TRY', 'ACQUIRE', 'BUSY', 'RELEASE'))
_HEADER = re.compile(r'--------- beginning of (?:main|system|crash|radio|events|security|kernel|stats)')
_POSITIVE = re.compile(r'[1-9][0-9]{0,18}')
_NONNEGATIVE = re.compile(r'0|[1-9][0-9]{0,18}')


@dataclass(frozen=True)
class Row:
    seq: int
    pid: int
    os_tid: int
    java_tid: int
    attempt: int
    role: str
    event: str
    job: str
    holder: int


def _generation(job):
    try:
        canonical = str(uuid.UUID(job))
    except (TypeError, ValueError, AttributeError) as exc:
        raise AssertionError(('invalid generation', job)) from exc
    assert canonical == job, ('noncanonical generation', job)
    return canonical


def parse(raw_log):
    """Parse all tagged raw log lines, not just recognizable claimant events.

    A malformed row must never silently disappear on PID filtering. Logcat may
    emit one or more initial buffer headers, but no other ignored content.
    """
    assert isinstance(raw_log, str)
    rows = []
    for line in raw_log.splitlines():
        if not rows and _HEADER.fullmatch(line):
            continue
        fields = line.split(' ')
        assert len(fields) == 9, ('invalid trace row', line)
        seq, pid, os_tid, java_tid, attempt, role, event, job, holder = fields
        assert all(_POSITIVE.fullmatch(x) for x in (seq, pid, os_tid, java_tid, attempt)), ('invalid trace number', line)
        assert _NONNEGATIVE.fullmatch(holder), ('invalid holder number', line)
        assert role in _ROLES and event in _EVENTS, ('unknown role/event', line)
        _generation(job)
        assert (event == 'BUSY') == (holder != '0'), ('invalid holder field', line)
        rows.append(Row(int(seq), int(pid), int(os_tid), int(java_tid), int(attempt), role, event, job, int(holder)))
    assert rows, 'empty claimant trace'
    return rows


def _same_claim(start, end, *, require_thread):
    assert (start.pid, start.attempt, start.role, start.job) == (end.pid, end.attempt, end.role, end.job), ('different claimant', start, end)
    if require_thread:
        assert (start.os_tid, start.java_tid) == (end.os_tid, end.java_tid), ('different claimant thread', start, end)


def verify(raw_log, pid, job, busy_count, ready_count, done_count, *, source_count=None):
    """Return the exact native, readiness, losing and successful claimants.

    Counts are event sequence numbers recorded at the three Android-side
    checkpoints; this selects the defined interval even if logging continues.
    TRY and winning/losing resolution are indivisible with respect to the trace
    (recorded while holding the registry mutex). Every observed acquisition must
    have exactly one matching release by the final relevant checkpoint.
    """
    assert _POSITIVE.fullmatch(str(pid)), ('invalid requested PID', pid)
    pid = int(pid)
    _generation(job)
    assert all(type(x) is int for x in (busy_count, ready_count, done_count)), 'invalid trace markers'
    assert 0 < busy_count < ready_count < done_count, 'unordered trace markers'
    if source_count is not None:
        assert type(source_count) is int and 0 < source_count < busy_count, 'unordered source marker'
    all_rows = [r for r in parse(raw_log) if r.pid == pid]
    assert len(all_rows) >= done_count, 'missing final trace marker'
    assert [r.seq for r in all_rows] == list(range(1, len(all_rows)+1)), 'lost, duplicated, reordered or truncated trace records'
    rows = all_rows[:done_count]
    assert all(r.job == job for r in rows), 'trace changed original generation'

    attempts = {}
    acquired = {}
    releases = {}
    active = None
    pending = None
    last_attempt = 0
    for r in rows:
        if r.event == 'TRY':
            assert pending is None, ('unresolved previous attempt', pending, r)
            assert r.attempt > last_attempt, ('reused/reordered attempt', r)
            last_attempt = r.attempt
            attempts[r.attempt] = r
            pending = r
        elif r.event in ('ACQUIRE', 'BUSY'):
            assert pending is not None, ('resolution without TRY', r)
            _same_claim(pending, r, require_thread=True)
            if r.event == 'ACQUIRE':
                assert active is None, ('overlapping active registrations', active, r)
                active = r
                acquired[r.attempt] = r
            else:
                assert active is not None and r.holder == active.attempt, ('BUSY not attributed to currently registered claimant', active, r)
            pending = None
        else:
            assert pending is None, ('release during unfinished registration', pending, r)
            assert active is not None, ('release without registration', r)
            _same_claim(active, r, require_thread=False)
            releases[r.attempt] = r
            active = None
        if r.seq == source_count:
            assert pending is None and active is None, ('registration still active at source cleanup', pending, active)
    assert pending is None and active is None and acquired.keys() == releases.keys(), 'unmatched registration at final checkpoint'

    lost = rows[busy_count-1]
    assert lost.event == 'BUSY' and lost.role == 'terminal', ('not original terminal BUSY checkpoint', lost)
    holder = acquired[lost.holder]
    holder_release = releases[holder.attempt]
    assert holder.role == 'readiness' and holder.seq < lost.seq < holder_release.seq <= ready_count, ('not held post-stop readiness claimant', holder, lost, holder_release)
    assert (holder.os_tid, holder.java_tid) != (lost.os_tid, lost.java_tid), ('readiness and rejected terminal must be on different threads', holder, lost)

    native_claims = [r for r in acquired.values() if r.role == 'native']
    assert len(native_claims) == 1, ('ambiguous native registration', native_claims)
    native = native_claims[0]
    native_release = releases[native.attempt]
    assert native.seq < native_release.seq < holder.seq, ('native lease still held or wrong acquisition ordering', native, native_release, holder)
    if source_count is not None:
        assert native_release.seq <= source_count < attempts[holder.attempt].seq < holder.seq, (
            'forced readiness did not follow source cleanup checkpoint', native_release, source_count, holder)

    middle_terminals = [r for r in rows[busy_count:ready_count] if r.role == 'terminal']
    assert not middle_terminals, ('unexpected terminal attempt between checkpoints', middle_terminals)
    middle = rows[ready_count-1]
    assert middle.role == 'readiness' and middle.event == 'RELEASE', ('readiness checkpoint not a completed claimant', middle)
    late_terminals = [r for r in rows[ready_count:done_count] if r.role == 'terminal']
    assert [r.event for r in late_terminals] == ['TRY', 'ACQUIRE', 'RELEASE'], ('corrected terminal did not claim exactly once', late_terminals)
    new_try, new_claim, new_release = late_terminals
    assert new_try.attempt > lost.attempt, ('not a new terminal attempt', new_try, lost)
    assert (new_try.os_tid, new_try.java_tid) == (lost.os_tid, lost.java_tid), ('terminal recheck used a different thread', new_try, lost)
    assert new_release.seq == done_count, ('final checkpoint not the successful terminal release', new_release)
    return {'native': native, 'native_release': native_release, 'readiness': holder,
            'readiness_release': holder_release, 'rejected_terminal': lost,
            'successful_terminal': new_claim, 'successful_release': new_release}
