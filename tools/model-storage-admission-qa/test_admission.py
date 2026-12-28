"""Independent, tiny allocated files; Linux host only. No network or Android runtime."""
import dataclasses as d
import hashlib
import multiprocessing as mp
import os
import signal
from pathlib import Path
import tempfile
import unittest
import uuid

from shapes import Asset, Demand, Prefix, Row, View
from admission import Refused, reserve, quote

FLOOR = 32 << 20
MAX = (1 << 63) - 1
GEN = 'f16ee930-e2da-4f7f-a0bc-a6844b7dc23a'
LGEN = '8348bf84-3437-40a2-9d3a-14dd21bc96ef'


def original(n, seed=11):
    return bytes((i * 31 + seed) % 251 for i in range(n))


def hash_(data):
    return hashlib.sha256(data).hexdigest()


def key(p):
    s = p.lstat()
    return (s.st_dev, s.st_ino)


def write_(p, data):
    with p.open('wb') as f:
        f.write(data)
        f.flush()
        os.fsync(f.fileno())


def race_one(root, owner, view, start, result):
    start.wait()
    try:
        r = reserve(root, owner, lambda: view)
        result.put(('OK', r.needed))
    except Refused as e:
        result.put((str(e), 0))


class Admission(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.root = Path(self.tmp.name)
        for dirname in ('legacy', 'owned', 'arb'):
            (self.root / dirname).mkdir(mode=0o700)
        self.q = os.statvfs(self.root).f_frsize
        # Deliberately non-aligned: prefix = 2 blocks + 1, model = 6 blocks + 31.
        self.total = self.q * 6 + 31
        data = original(self.total)
        a = Asset('speech.bin', 'qa:one', self.total, hash_(data))
        self.group = self.root / 'owned' / a.name
        self.group.mkdir(mode=0o700)
        (self.group/"writer.lock").touch(mode=0o600)
        self.stage = self.group / (GEN + '.part')
        prefix = data[:self.q * 2 + 1]
        write_(self.stage, prefix)
        self.owner = Prefix(a, GEN, key(self.stage), len(prefix), hash_(prefix))
        self.candidate = self.root / 'arb' / (GEN + '.candidate')
        self.slot = self.root / 'arb' / 'slot'
        self.path, self.demand, self.row = self.make_legacy('vad.bin', 8, LGEN, self.q*5+3, self.q*2)
        self.view = View((self.demand,), (self.row,))

    def make_legacy(self, name, row, gen, total, done, status='RUNNING'):
        a = Asset(name, 'qa:'+name, total, '9'*64)
        path = self.root/'legacy'/(name + ('.'+gen if gen else '')+'.part')
        write_(path, original(done, 5))
        return path, Demand(a, row, gen, key(path)), Row(row, a.source, gen, str(path), status, done, total)

    def ask(self, view=None, owner=None, cap=None):
        v = self.view if view is None else view
        return reserve(self.root, owner or self.owner, lambda: v, cap=cap)

    def existing(self, n=0, new=(), cap=None, owner=None):
        return quote(self.root, owner or self.owner, lambda:self.view, n, new, cap=cap)

    def denied(self, reason, fn):
        with self.assertRaises(Refused) as caught:
            fn()
        self.assertEqual(reason, str(caught.exception))

    def pristine(self):
        self.assertFalse(self.slot.exists())
        self.assertFalse(self.candidate.exists())
        self.assertEqual(self.stage.read_bytes(), original(self.total)[:self.owner.offset])

    def test_peak_equals_full_candidate_plus_legacy_growth_and_one_floor(self):
        # 7 blocks full candidate (NOT 4 missing); 6 - 2 blocks legacy; old prefix already allocated.
        required = FLOOR + self.q * 11
        self.denied('SPACE', lambda:self.ask(cap=required - 1))
        self.pristine()
        r = self.ask(cap=required)
        self.assertEqual((self.q*4,self.q*7,0,FLOOR,required,required),
                         (r.legacy,r.candidate,r.new_legacy,r.floor,r.needed,r.capped_free))
        self.assertGreaterEqual(r.actual_free,r.capped_free)
        self.assertEqual(b'',self.candidate.read_bytes())
        self.assertTrue(self.slot.is_file())
        print('REAL statvfs usable=%d block=%d; capped boundary=%d; legacy future=%d candidate future=%d prefix on disk=%d' %
              (r.actual_free,r.unit,r.needed,r.legacy,r.candidate,self.owner.offset), flush=True)

    def test_cold_quote_accounts_materialized_candidate_once_and_never_enqueues(self):
        budget=self.ask()
        request=Asset('new.gguf','qa:new',self.q+9,'4'*64)
        part=original(3*self.q+1)
        write_(self.candidate,part)
        future=FLOOR+self.q*(4+3+2)  # legacy, unwritten candidate blocks, prospective OS request.
        self.denied('SPACE',lambda:self.existing(len(part),(request,),future-1))
        r=self.existing(len(part),(request,),future)
        self.assertEqual((self.q*4,self.q*3,self.q*2,future),(r.legacy,r.candidate,r.new_legacy,r.needed))
        self.assertEqual(self.candidate.read_bytes(),part)
        self.assertEqual(self.stage.read_bytes(),original(self.total)[:self.owner.offset])
        self.assertEqual(len(list((self.root/'legacy').iterdir())),1)
        # Real full candidate and old prefix coexist on disk. No publish or release counted in advance.
        write_(self.candidate,original(self.total))
        r=self.existing(self.total)
        self.assertEqual((0,FLOOR+self.q*4),(r.candidate,r.needed))
        self.assertEqual((self.stage.stat().st_size,self.candidate.stat().st_size),(self.owner.offset,self.total))
        self.assertGreaterEqual(self.candidate.stat().st_blocks*512,self.total)
        print('fsynced coexistence: prefix=%d candidate=%d; candidate future %d -> %d -> %d' %
              (self.owner.offset,self.total,budget.candidate,self.q*3,r.candidate),flush=True)

    def test_both_live_rows_added_once_terminal_row_costs_no_second_copy(self):
        _,d2,r2=self.make_legacy('translate.gguf',9,None,self.q*3,self.q,'PAUSED')
        _,d3,r3=self.make_legacy('done.bin',10,str(uuid.uuid4()),self.q*2,self.q*2,'SUCCESSFUL')
        result=self.ask(View((self.demand,d2,d3),(r3,r2,self.row)))
        self.assertEqual(self.q*6,result.legacy)
        self.assertEqual(FLOOR+self.q*13,result.needed)

    def test_pending_zero_with_exact_generation_and_absent_file_costs_full(self):
        self.path.unlink()
        v=View((d.replace(self.demand,key=None),),(d.replace(self.row,status='PENDING',count=0),))
        self.assertEqual(self.q*6,self.ask(v).legacy)

    def test_ambiguous_inventory_is_not_zero(self):
        for tag,v in [
            ('unknown view',None),('missing row',View((self.demand,),())),('orphan',View((),(self.row,))),
            ('PREPARING',View((d.replace(self.demand,row=-2),),())),
            ('duplicate id',View((self.demand,),(self.row,self.row))),
            ('duplicate owner',View((self.demand,self.demand),(self.row,))),
            ('wrong source',View((self.demand,),(d.replace(self.row,source='qa:else'),))),
            ('wrong token',View((self.demand,),(d.replace(self.row,gen=GEN),))),
            ('local hidden',View((self.demand,),(d.replace(self.row,dest=''),))),
            ('wrong destination',View((self.demand,),(d.replace(self.row,dest=str(self.stage)),))),
            ('unknown representation length',View((self.demand,),(d.replace(self.row,declared_total=None),))),
            ('changed representation length',View((self.demand,),(d.replace(self.row,declared_total=self.demand.asset.total+1),))),
            ('unknown status',View((self.demand,),(d.replace(self.row,status='UNKNOWN'),))),
            ('failed unreconciled',View((self.demand,),(d.replace(self.row,status='FAILED'),))),
            ('premature success',View((self.demand,),(d.replace(self.row,status='SUCCESSFUL'),))),
            ('negative',View((self.demand,),(d.replace(self.row,count=-1),))),
            ('past end',View((self.demand,),(d.replace(self.row,count=self.demand.asset.total+1),))),
            ('stale count',View((self.demand,),(d.replace(self.row,count=self.row.count-1),))),
            ('bad volume',View((d.replace(self.demand,key=(self.demand.key[0]+1,self.demand.key[1])),),(self.row,))),
        ]:
            with self.subTest(tag=tag):
                self.denied('RECONCILE',lambda:reserve(self.root,self.owner,lambda:v))
                self.pristine()

    def test_sparse_stage_does_not_earn_written_byte_credit(self):
        with self.path.open('wb') as f:
            f.truncate(self.row.count)
            os.fsync(f.fileno())
        self.assertLess(self.path.stat().st_blocks*512,self.row.count)
        self.denied('RECONCILE',self.ask)
        self.pristine()

    def test_same_size_stage_replacement_and_hardlink_alias_refused(self):
        alt=self.path.with_suffix('.new');write_(alt,self.path.read_bytes())
        alt.replace(self.path)
        self.denied('RECONCILE',self.ask)
        self.path.unlink();os.link(self.stage,self.path)
        self.view = View((d.replace(self.demand,key=key(self.path)),),(d.replace(self.row,count=self.owner.offset),))
        self.denied('RECONCILE',self.ask)
        self.pristine()

    def test_owned_prefix_and_install_destination_bound_independently_of_row_id(self):
        other=View((d.replace(self.demand,asset=self.owner.asset),),(self.row,))
        self.denied('RECONCILE',lambda:self.ask(other))
        for invalid in (d.replace(self.owner,digest='0'*64),d.replace(self.owner,offset=self.owner.offset-1),
                        d.replace(self.owner,gen='../bad'),d.replace(self.owner,key=(-1,0))):
            self.denied('RECONCILE',lambda:self.ask(owner=invalid))
        self.pristine()

    def test_inventory_is_bracketed_not_just_the_last_or_first_sum(self):
        self.row2=d.replace(self.row,row=22)
        self.demand2=d.replace(self.demand,row=22)
        views=iter((self.view,View((self.demand2,),(self.row2,))))
        self.denied('STALE',lambda:reserve(self.root,self.owner,lambda:next(views)))
        self.pristine()

    def test_changed_local_checkpoint_at_second_observation_refused(self):
        n=0
        def changed():
            nonlocal n
            n+=1
            if n==2:
                write_(self.stage,b'!'*self.owner.offset)
            return self.view
        self.denied('RECONCILE',lambda:reserve(self.root,self.owner,changed))
        self.assertFalse(self.slot.exists());self.assertFalse(self.candidate.exists())

    def test_duplicate_slot_across_processes_and_fresh_process_after_exit(self):
        ctx=mp.get_context('fork'); barrier=ctx.Barrier(2); out=ctx.Queue()
        children=[ctx.Process(target=race_one,args=(self.root,self.owner,self.view,barrier,out)) for _ in range(2)]
        for p in children:p.start()
        for p in children:p.join(8);self.assertEqual(p.exitcode,0)
        x=sorted(out.get(timeout=2)[0] for _ in children)
        self.assertEqual(['DUPLICATE','OK'],x)
        self.denied('DUPLICATE',self.ask)
        self.assertEqual(self.existing().candidate,7*self.q)
        print('two independent processes competing for one slot:',x,flush=True)

    def test_duplicate_new_legacy_and_owned_asset_cannot_share_install(self):
        self.ask()
        for reqs in ((self.owner.asset,),(self.demand.asset,), (self.demand.asset,self.demand.asset),
                     (Asset('another.gguf','qa:new',1000,'4'*64),)*2):
            self.denied('RECONCILE',lambda:self.existing(new=reqs))

    def test_candidate_count_inode_slot_and_generation_survive_no_guessing(self):
        self.ask()
        self.denied('RECONCILE',lambda:self.existing(None))
        self.denied('RECONCILE',lambda:self.existing(1))
        self.denied('RECONCILE',lambda:self.existing(owner=d.replace(self.owner,asset=d.replace(self.owner.asset,pin='9'*64))))
        alt=self.candidate.with_suffix('.new');write_(alt,b'');alt.replace(self.candidate)
        self.denied('RECONCILE',self.existing)
        write_(self.slot,b'{')
        self.denied('RECONCILE',self.existing)
        self.assertTrue(self.candidate.is_file())

    def test_orphan_candidate_or_partial_receipt_refuses_new_claim(self):
        write_(self.candidate,b'old')
        self.denied('RECONCILE',self.ask)
        self.assertEqual(b'old',self.candidate.read_bytes());self.assertFalse(self.slot.exists())
        self.candidate.unlink();write_(self.slot,b'bad')
        self.denied('RECONCILE',self.ask)
        self.assertFalse(self.candidate.exists())

    def test_killed_claim_owner_does_not_free_slot_or_allow_another_model(self):
        ctx = mp.get_context('fork')
        parent, child = ctx.Pipe(duplex=False)

        def take():
            try:
                self.ask()
                child.send('RESERVED')
                signal.pause()
            finally:
                child.close()

        p = ctx.Process(target=take)
        p.start();child.close()
        try:
            self.assertTrue(parent.poll(8))
            self.assertEqual('RESERVED',parent.recv())
            p.kill()
            p.join(8)
            self.assertLess(p.exitcode,0)
            other = d.replace(self.owner,asset=d.replace(self.owner.asset,name='other.bin'))
            group = self.root/'owned'/'other.bin'
            group.mkdir(mode=0o700)
            (group/'writer.lock').touch(mode=0o600)
            otherstage=group/(GEN+'.part')
            write_(otherstage,self.stage.read_bytes())
            other=d.replace(other,key=key(otherstage))
            self.denied('DUPLICATE',lambda:self.ask(owner=other))
            self.assertEqual(self.existing().candidate,7*self.q)
            print('cold quote after SIGKILL of acknowledged reservation owner:',p.pid,flush=True)
        finally:
            if p.is_alive():
                p.kill();p.join(8)
            parent.close()

    def test_removed_lock_and_symlinked_candidate_cannot_authorize(self):
        (self.group/'writer.lock').unlink()
        self.denied('RECONCILE',self.ask)
        self.pristine()
        (self.group/'writer.lock').touch(mode=0o600)
        self.ask()
        alt=self.candidate.with_suffix('.old')
        self.candidate.rename(alt)
        self.candidate.symlink_to(alt)
        self.denied('RECONCILE',self.existing)
        self.assertTrue(alt.is_file())

    def test_existing_catalog_onnx_and_mixed_case_translator_rows(self):
        _,d1,r1=self.make_legacy('whisperseg-ja-asmr.onnx',9,None,self.q*4,self.q)
        _,d2,r2=self.make_legacy('Hy-MT2-1.8B-Q4_K_M.gguf',10,str(uuid.uuid4()),self.q*3,self.q)
        self.view=View((d1,d2),(r1,r2))
        r=self.ask()
        self.assertEqual(self.q*5,r.legacy)
        alias=d.replace(d2.asset,name=d2.asset.name.lower(),source='qa:alias')
        self.denied('RECONCILE',lambda:self.existing(new=(alias,)))
        same_source=d.replace(d2.asset,name='second.gguf')
        self.denied('RECONCILE',lambda:self.existing(new=(same_source,)))

    def test_changed_prospective_batch_equal_rounded_size_is_stale(self):
        self.ask()
        a=Asset('new.bin','qa:new',500,'5'*64)
        requests=[a]
        reads=0
        def read():
            nonlocal reads
            reads+=1
            if reads==2:
                requests[:]=[d.replace(a,name='other.gguf',source='qa:other',total=1500)]
            return self.view
        self.denied('STALE',lambda:quote(self.root,self.owner,read,0,requests))

    def test_reserved_epoch_keeps_old_inode_alive_even_if_candidate_name_is_unlinked(self):
        self.ask()
        original_key=key(self.candidate)
        self.candidate.unlink()
        write_(self.candidate,b'')
        # The old inode has a second, private name. The kernel cannot recycle it for the replacement.
        self.assertNotEqual(key(self.candidate),original_key)
        self.assertEqual(key(self.root/'arb'/'anchor'),original_key)
        self.denied('RECONCILE',self.existing)

    def test_signed_64_bit_lengths_above_two_gib_and_overflow_refuse(self):
        large=3_094_623_691
        v=View((d.replace(self.demand,asset=d.replace(self.demand.asset,total=large)),),(d.replace(self.row,declared_total=large),))
        # Cap cannot invent capacity. Force a deterministic denial on both small and large volumes.
        self.denied('SPACE',lambda:self.ask(v,cap=1<<31))
        self.pristine()
        for n in (MAX, MAX - self.q + 1, MAX+1, 0,-5):
            with self.subTest(total=n):
                bad=View((d.replace(self.demand,asset=d.replace(self.demand.asset,total=n)),),(d.replace(self.row,declared_total=n),))
                self.denied('RECONCILE',lambda:self.ask(bad))
        self.pristine()


if __name__=='__main__':
    unittest.main(verbosity=2)
