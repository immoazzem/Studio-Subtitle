"""Adversarial host controls around the single genuine PREPARING promotion."""
from dataclasses import replace
import unittest

from test_successor_oracle import held, journal, OLD, NEW, ROW, TOKEN, NAME, URI, STAMP
import preparing_oracle as gate

def preparing():
    values, stamp = journal()
    values[NAME] = -2
    return values, stamp

def promoted():
    values, stamp = journal()
    return values, (stamp[0], stamp[1]+1, 'b'*64)

class PreparingOracle(unittest.TestCase):
    def setUp(self):
        self.a = held()
        self.b = held(reader=502,count=589824)

    def unchanged(self, *, a=None, b=None, start=None, end=None, rowid=ROW, token=TOKEN, new=None):
        return gate.same_preparing(self.a if a is None else a, self.b if b is None else b,
             before_journal=preparing() if start is None else start, after_journal=preparing() if end is None else end,
             rowid=rowid, token=token, old_pid=OLD,new_pid=new)

    def promotion(self, *, a=None, b=None, start=None, end=None, rowid=ROW, token=TOKEN, new=NEW):
        return gate.promoted_once(self.a if a is None else a,self.b if b is None else b,
             before_journal=preparing() if start is None else start, after_journal=promoted() if end is None else end,
             rowid=rowid,token=token,old_pid=OLD,new_pid=new)

    def test_real_preparing_survives_kill_and_cold_before_activity(self):
        self.assertEqual(self.unchanged(),(ROW,TOKEN))
        self.assertEqual(self.unchanged(new=NEW),(ROW,TOKEN))

    def test_persisted_id_promotes_only_when_cold_ui_observes_original_row(self):
        self.assertEqual(self.promotion(),(ROW,TOKEN))
        self.assertEqual(self.promotion(end=(journal()[0],(STAMP[0],STAMP[1],'c'*64))),(ROW,TOKEN))

    def test_no_premature_positive_persistence_or_unchanged_negative_promotion(self):
        for snap in (journal(), promoted()):
            with self.subTest(snap=snap), self.assertRaises(AssertionError): self.unchanged(start=snap)
            with self.subTest(snap=snap), self.assertRaises(AssertionError): self.unchanged(end=snap)
        with self.assertRaises(AssertionError): self.promotion(end=preparing())
        with self.assertRaises(AssertionError): self.promotion(start=journal())
        with self.assertRaises(AssertionError): self.promotion(end=journal())

    def test_changed_source_token_or_stage_field_refused(self):
        for key, value in [(NAME,-1),(NAME,False),(NAME,'-2'),('stage:'+NAME,'0'*36),
            ('stage:'+NAME,TOKEN.upper()), ('request-source:'+NAME,URI+'/other'),('other',1)]:
            before, stamp = preparing()
            before[key] = value
            with self.subTest(key=key,value=value), self.assertRaises((AssertionError,ValueError)): self.unchanged(end=(before,stamp))
        for key,value in [(NAME,ROW+1),(NAME,str(ROW)),('stage:'+NAME,'f304eadc-5112-4645-8a38-8db7ab1ed169'),('request-source:'+NAME,URI+'/other'),('extra',1)]:
            data, stamp = promoted(); data[key] = value
            with self.subTest(key=key,value=value), self.assertRaises((AssertionError,ValueError)): self.promotion(end=(data,stamp))

    def test_raw_preparing_bytes_and_inode_cannot_change_before_ui(self):
        for stamp in [(25,444,'a'*64),(25,443,'b'*64),(25,0,'a'*64),(25,443,''),'a'*64,None]:
            with self.subTest(stamp=stamp),self.assertRaises(AssertionError): self.unchanged(end=(preparing()[0],stamp))
        same = preparing()
        with self.assertRaises(AssertionError): self.unchanged(start=same,end=same)
        with self.assertRaises(AssertionError): self.promotion(end=(promoted()[0],(0,1,'b'*64)))

    def test_same_qualified_stage_and_actual_prefix_required_both_boundaries(self):
        for bad in [replace(self.b,identity=(42,122)),replace(self.b,prefix=401408),replace(self.b,size=589824),
            replace(self.b,digest='0'*64),replace(self.b,count=0),replace(self.b,count=589825),replace(self.b,count=401407),
            replace(self.b,reader=self.a.reader),replace(self.b,reader=OLD),replace(self.b,process=OLD),replace(self.b,reader=NEW)]:
            with self.subTest(bad=bad),self.assertRaises(AssertionError): self.unchanged(b=bad,new=NEW)
            with self.subTest(bad=bad),self.assertRaises(AssertionError): self.promotion(b=bad)

    def test_distinct_cold_actor_and_actual_return_id(self):
        for n in (None,False,OLD):
            with self.subTest(n=n),self.assertRaises(AssertionError): self.promotion(new=n)
        for row in (-2,0,True,'17'):
            with self.subTest(row=row),self.assertRaises(AssertionError): self.unchanged(rowid=row)
        with self.assertRaises(AssertionError): self.promotion(rowid=ROW+1)

if __name__ == '__main__':
    unittest.main(verbosity=2)
