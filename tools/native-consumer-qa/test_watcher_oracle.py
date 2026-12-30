"""Adversarial controls for the independent UI watcher snapshot gate."""
import json
import unittest
import watcher_oracle as gate

OLD=4050
NEW=4123
ID=22
TOKEN='a3e281a0-7ea2-423b-b809-4ac8a91082a0'


def marks():
    pid=str(NEW)
    return ({'pid':pid,'phase':'cold-before-ui','watcher':'absent'},
            {'pid':pid,'phase':'pipeline-auto','row':str(ID),'token':TOKEN,'label':gate.LABEL,
             'progress':'0.125','stop':'visible','competitor':'held','stale_owner':'held'},
            {'pid':pid,'phase':'pipeline-settled','downloading':'false','error':'none','ready_label':gate.READY})


def check(values=None,**ident):
    expected=dict(old_pid=OLD,new_pid=NEW,rowid=ID,token=TOKEN)
    expected.update(ident)
    return gate.verify_ui(*(marks() if values is None else values),**expected)


class WatcherOracle(unittest.TestCase):
    def test_positive_three_same_process_boundary_records(self):
        self.assertEqual(check(),(ID,TOKEN))
        self.assertEqual(check(old_pid=str(OLD),new_pid=str(NEW)),(ID,TOKEN))
        for progress in ('0.140625','1.0E-6','0.000001'):
            values=marks();values[1]['progress']=progress
            self.assertEqual(check(values),(ID,TOKEN))

    def test_live_marker_gate_before_peer_release(self):
        before,observing,_=marks()
        args=dict(old_pid=OLD,new_pid=NEW,rowid=ID,token=TOKEN)
        self.assertEqual(gate.verify_live(before,observing,**args),(ID,TOKEN))
        observing['competitor']='admitted'
        with self.assertRaises(AssertionError):gate.verify_live(before,observing,**args)

    def test_direct_test_fetch_or_preinitialized_watcher_refused(self):
        for field,value in [('phase','direct-fetch'),('watcher','active')]:
            values=marks();values[0][field]=value
            with self.assertRaises(AssertionError):check(values)
        values=marks();values[1]['phase']='test-fetch'
        with self.assertRaises(AssertionError):check(values)

    def test_exact_row_token_actor_and_labels_required(self):
        for key,v in [('pid',str(OLD)),('row','23'),('row','022'),('token',TOKEN.upper()),('token','bad'),
                      ('label','Downloading model'),('stop','invisible'),('competitor','admitted'),('stale_owner','admitted')]:
            values=marks();values[1][key]=v
            with self.subTest(key=key,v=v),self.assertRaises(AssertionError):check(values)
        for ident in (dict(old_pid=NEW),dict(new_pid=OLD),dict(old_pid=0),dict(new_pid='04123'),dict(new_pid=True),
                      dict(rowid=0),dict(rowid=True),dict(rowid='22'),dict(rowid=23),dict(token=TOKEN.upper()),dict(token='bad')):
            with self.subTest(ident=ident),self.assertRaises(AssertionError):check(**ident)

    def test_progress_not_assumed_from_full_allocated_length(self):
        for p in ('0','0.0','-0.1','1.0','0.140626','NaN','Infinity','1E+999',' 0.1','00.125','1..0','046','',0.1):
            values=marks();values[1]['progress']=p
            with self.subTest(p=p),self.assertRaises(AssertionError):check(values)

    def test_settlement_must_have_actual_ready_and_no_error(self):
        for key,v in [('pid',str(OLD)),('phase','pipeline-auto'),('downloading','true'),('error','writer busy'),('ready_label','Download tracking ended')]:
            values=marks();values[2][key]=v
            with self.subTest(key=key,v=v),self.assertRaises(AssertionError):check(values)
        for i in range(3):
            values=marks();values[i]['invented']='success'
            with self.assertRaises(AssertionError):check(values)
            values=marks();values[i].pop(next(iter(values[i])))
            with self.assertRaises(AssertionError):check(values)

    def test_parse_snapshot_strict_and_duplicate_fields_refused(self):
        for value in marks():self.assertEqual(gate.parse_snapshot(json.dumps(value)),value)
        for raw in ('{}x','[]','{"pid":"1","pid":"1"}','{"pid":1}','{"pid":null}','{"watcher":[]}','{"watcher":{}}','"value"','', '{"x":"'+'x'*4097+'"}'):
            with self.subTest(raw=raw[:80]),self.assertRaises(AssertionError):gate.parse_snapshot(raw)

    def test_actual_viewmodel_job_trace_order(self):
        labels=[gate.CHECKING,gate.LABEL,gate.VERIFY,gate.READY,'Download tracking ended']
        gate.verify_job_trace(labels)
        for seq in ([gate.CHECKING,gate.READY,gate.VERIFY,gate.LABEL], [gate.CHECKING,gate.VERIFY,gate.READY,'Download tracking ended'],
                    labels+[gate.READY],labels+[gate.LABEL],labels+['Stopped: error'], ['Direct fetch',*labels[1:]],
                    [gate.CHECKING,gate.LABEL,gate.READY,'Download tracking ended']):
            with self.subTest(seq=seq),self.assertRaises(AssertionError):gate.verify_job_trace(seq)


if __name__=='__main__':unittest.main(verbosity=2)
