"""Host gate for the real accepted-enqueue / PREPARING crash.

Each stage witness must be independently parsed by stage_oracle.parse with
the actual positive row ID returned by enqueue, and the journal token; that
parser proves the sole binder row's ID, precise source/URI/description, and
raw stage bytes. The journal is NOT itself evidence of an issued Android ID
until it is promoted by the ordinary cold Activity watcher.
"""
import re
import uuid

import stage_oracle as stage
import successor_oracle as successor

PREPARING = -2
KEYS = {stage.NAME, 'stage:' + stage.NAME, 'request-source:' + stage.NAME}


def checked_journal(snapshot, *, rowid, token, preparing):
    """Require the exact three keys plus actual physical journal and raw SHA."""
    assert type(rowid) is int and rowid > 0, 'missing actual issued Android ID'
    assert type(token) is str and str(uuid.UUID(token)) == token, 'noncanonical attempt token'
    assert type(preparing) is bool
    assert type(snapshot) is tuple and len(snapshot) == 2, 'missing journal'
    values, stamp = snapshot
    expected = PREPARING if preparing else rowid
    assert type(values) is dict and set(values) == KEYS
    assert type(values[stage.NAME]) is int and values[stage.NAME] == expected, 'wrong persisted transfer phase or ID'
    assert values['stage:' + stage.NAME] == token and values['request-source:' + stage.NAME] == stage.URL
    assert type(stamp) is tuple and len(stamp) == 3, 'missing physical journal identity'
    assert all(type(n) is int and n > 0 for n in stamp[:2]), 'invalid physical journal identity'
    assert type(stamp[2]) is str and re.fullmatch('[a-f0-9]{64}', stamp[2]), 'missing raw journal SHA'
    return stamp


def same_stage(initial, later, *, old_pid, new_pid=None):
    """Retain the same independent byte, reader, inode and counter predicates."""
    excluded = successor._ui(old_pid, new_pid)
    successor._held(initial, excluded)
    successor._held(later, excluded)
    assert later.reader not in {initial.reader, initial.process} and later.process != initial.reader, 'observer reused an earlier native reader PID'
    assert initial.identity == later.identity, 'successor stage inode changed'
    assert later.count >= initial.count, 'real provider progress decreased'


def same_preparing(initial, later, *, before_journal, after_journal, rowid, token, old_pid, new_pid=None):
    """Survive a literal kill, then a separate cold process before Activity launch."""
    same_stage(initial, later, old_pid=old_pid, new_pid=new_pid)
    a = checked_journal(before_journal, rowid=rowid, token=token, preparing=True)
    b = checked_journal(after_journal, rowid=rowid, token=token, preparing=True)
    assert before_journal[0] is not after_journal[0], 'journal evidence reuses same snapshot'
    assert a == b and before_journal[0] == after_journal[0], 'PREPARING journal changed before ordinary watcher'
    return rowid, token


def promoted_once(initial, later, *, before_journal, after_journal, rowid, token, old_pid, new_pid):
    """Cold Activity persisted the original real row ID, no change to token/source."""
    assert new_pid is not None, 'promotion requires a distinct cold UI process'
    same_stage(initial, later, old_pid=old_pid, new_pid=new_pid)
    a = checked_journal(before_journal, rowid=rowid, token=token, preparing=True)
    b = checked_journal(after_journal, rowid=rowid, token=token, preparing=False)
    assert before_journal[0] is not after_journal[0], 'journal evidence reuses same snapshot'
    assert a[2] != b[2], 'durable serialized ID unmodified'
    # SharedPreferences may atomically replace the inode. Do not demand either
    # a new inode or inode reuse; the raw bytes must differ and both must have
    # their independently inspected positive physical identity.
    assert dict(before_journal[0], **{stage.NAME: rowid}) == after_journal[0], 'promotion changed metadata beyond the row ID'
    return rowid, token
