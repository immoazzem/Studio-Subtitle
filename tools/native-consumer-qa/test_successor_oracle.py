"""Adversarial continuity controls for one independently qualified successor."""
from dataclasses import replace
import unittest
from test_stage_oracle import parse,row,TOKEN,URI,NAME,raw
import stage_oracle as stage
import successor_oracle as gate

OLD=2089
NEW=2190
ROW=17
STAMP=(25,443,'a'*64)
HELD_TREE='TREE stage 42 121 4194304 589824:52,3604480:00'
FINAL_TREE='TREE final 42 121 4194304 4194304:52'


def journal():
    return ({NAME:ROW,'stage:'+NAME:TOKEN,'request-source:'+NAME:URI}, STAMP)


def held(*,reader=501,principal=402,count=401408):
    return parse('stage',HELD_TREE,[row(count=count)],child=raw(pid=reader),principal=principal)


def final():
    return parse('final',FINAL_TREE,[],child=raw(pid=503))


def check(a=None,b=None,*,before=None,after=None,old=OLD,new=NEW):
    return gate.same_held(held() if a is None else a, held(reader=502,count=589824) if b is None else b,
        before_journal=journal() if before is None else before, after_journal=journal() if after is None else after,
        old_pid=old,new_pid=new)


class SuccessorOracle(unittest.TestCase):
    def test_retained_parser_positive_same_stage_and_advancing_row_count(self):
        self.assertEqual(check(),(ROW,TOKEN))
        self.assertEqual(check(new=None),(ROW,TOKEN))
        self.assertEqual(check(b=held(reader=502)),(ROW,TOKEN))
        self.assertEqual(check(before=(journal()[0],b'a'*64),after=(journal()[0],'a'*64)),(ROW,TOKEN))

    def test_same_held_not_just_full_logical_length_or_row_count(self):
        for evidence in [replace(held(reader=502),prefix=401408),replace(held(reader=502),size=589824),
            replace(held(reader=502),digest='0'*64),replace(held(reader=502),identity=(42,122)),
            replace(held(reader=502),identity=(0,121)),replace(held(reader=502),count=0),
            replace(held(reader=502),count=589825),replace(held(reader=502),count=True),
            replace(held(reader=502),count=401407)]:
            with self.subTest(evidence=evidence), self.assertRaises(AssertionError):check(b=evidence)

    def test_changed_journal_row_token_source_digest_inode_or_shape(self):
        for key,val in [(NAME,ROW+1),(NAME,0),(NAME,True),(NAME,str(ROW)),('stage:'+NAME,'broken'),
            ('stage:'+NAME,TOKEN.upper()),('stage:'+NAME,'b409eadc-5112-4645-8a38-8db7ab1ed169'),
            ('request-source:'+NAME,URI+'/other'),('extra',1)]:
            changed,stamp=journal();changed[key]=val
            with self.subTest(key=key,val=val),self.assertRaises(AssertionError):check(after=(changed,stamp))
        changed,stamp=journal();del changed['stage:'+NAME]
        with self.assertRaises(AssertionError):check(after=(changed,stamp))
        for stamp in [(25,444,'a'*64),(25,443,'b'*64),(25,443,''),(25,443), (25,0,'a'*64), 'invalid', None, 1]:
            with self.subTest(stamp=stamp),self.assertRaises(AssertionError):check(after=(journal()[0],stamp))
        before=journal()
        with self.assertRaises(AssertionError):check(before=before,after=before)

    def test_role_process_independence_and_native_reader_freshness(self):
        for b in [held(reader=501),replace(held(reader=502),process=501),replace(held(reader=502),reader=402),
                  replace(held(reader=502),process=OLD),replace(held(reader=502),reader=OLD),
                  replace(held(reader=502),process=NEW),replace(held(reader=502),reader=NEW),
                  replace(held(reader=502),reader=0)]:
            with self.subTest(b=b),self.assertRaises(AssertionError):check(b=b)
        for old,new in [(0,NEW),(OLD,OLD),(str(OLD),OLD),(OLD,True),(False,NEW),(OLD,'02190')]:
            with self.subTest(old=old,new=new),self.assertRaises(AssertionError):check(old=old,new=new)

    def test_exact_publication_of_same_inode_after_cold_watcher(self):
        a=held(reader=502,count=588000);b=final()
        gate.same_final(a,b,old_pid=OLD,new_pid=NEW)
        for bad in [replace(b,identity=(42,126)),replace(b,size=589824),replace(b,prefix=589824),
                    replace(b,digest=gate.HELD_SHA),replace(b,count=1),replace(b,count=False),
                    replace(b,reader=502),replace(b,process=NEW)]:
            with self.subTest(bad=bad),self.assertRaises(AssertionError):gate.same_final(a,bad,old_pid=OLD,new_pid=NEW)
        with self.assertRaises(AssertionError):gate.same_final(a,b,old_pid=OLD,new_pid=None)

    def test_peer_counts_exactly_one_connection_get_and_actual_offer_extent(self):
        gate.verify_peer(1,1,589824)
        gate.verify_peer(1,1,4194304,complete=True)
        for x in [(2,1,589824),(1,2,589824),(0,0,589824),(1,1,4194304),(1,1,401408),
                  (True,1,589824),(1,True,589824)]:
            with self.subTest(x=x),self.assertRaises(AssertionError):gate.verify_peer(*x)
        for x in [(1,1,589824),(2,2,4194304)]:
            with self.subTest(x=x),self.assertRaises(AssertionError):gate.verify_peer(*x,complete=True)


if __name__=='__main__':unittest.main(verbosity=2)
