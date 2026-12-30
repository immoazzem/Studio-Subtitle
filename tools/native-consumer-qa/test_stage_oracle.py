import base64,json,unittest,uuid
from test_volume_oracle import context,raw,BODY,P
import volume_witness as volume
import stage_oracle as gate

N="1"*32
TOKEN="b409eadc-5112-4645-8a38-8db7ab1ed168"
CTX=volume.coordinate(context(),"399",10123)
NAME="qa-retirement-provider.bin"
URI="http://127.0.0.1:37371/retirement-provider"
def row(**kw):
    r=dict(id=17,status=2,count=401408,total=4194304,uri=URI,
      local="file://"+CTX.selected+"/"+NAME+"."+TOKEN+".part",
      description="Download continues if you leave the app. Ref: "+TOKEN)
    r.update(kw);return r
def enc(s):return base64.urlsafe_b64encode(s.encode()).decode().rstrip("=")
def broadcast(tree,rows,principal=402,child=None,n=N):
    actual=raw() if child is None else child
    data="|".join((n,str(principal),enc(actual+"\n"+tree),enc(json.dumps(rows))))
    return "Broadcasting: Intent { act=com.studiosubtitle.qa.OBSERVE }\nBroadcast completed: result=47, data=\""+data+"\"\n"
def parse(mode,tree,rows,t=TOKEN,id=17,**kw):
    return gate.parse(broadcast(tree,rows,**kw),N,CTX,BODY,["399"],mode,t,id)
class Gate(unittest.TestCase):
    def test_empty_only_when_real_marker_and_zero_binder_rows(self):
        self.assertEqual(0,parse("quiet","TREE quiet EMPTY",[],None,None).size)
        for m,r in ((raw(fi=222),[]),(raw(),[row()])):
            with self.assertRaises(AssertionError):parse("quiet","TREE quiet EMPTY",r,None,None,child=m)
    def test_live_prefix_not_row_count_not_length(self):
        a=parse("stage","TREE stage 42 121 4194304 589824:52,3604480:00",[row()])
        self.assertEqual((42,121),a.identity);self.assertEqual(589824,a.prefix)
        self.assertEqual(401408,a.count)
        for bytes_ in ("4194304:52","589824:52,3604479:00,1:01","2048:52,4192256:00"):
            with self.assertRaises(AssertionError):parse("stage","TREE stage 42 121 4194304 "+bytes_,[row()])
    def test_real_row_must_match_unique_id_address_token_count_and_status(self):
        tree="TREE stage 42 121 8192 8192:52"
        for rr in ([],[row(),row()], [row(status=1)],[row(id=18)],[row(uri=URI+"/wrong")],
                   [row(local="file:///wrong")],[row(description="other")],[row(total=-1)],[row(count=0)]):
            with self.subTest(rr=rr),self.assertRaises(AssertionError):parse("stage",tree,rr)
    def test_final_requires_entire_stream_exact_pin_and_empty_actual_provider(self):
        a=parse("final","TREE final 42 121 4194304 4194304:52",[])
        self.assertEqual(4194304,a.size)
        for tree,rows in (("TREE final 42 121 4194304 4194303:52",[]),("TREE final 42 121 8192 8192:52",[]),
              ("TREE final 42 121 4194304 4194304:52",[row()]),("TREE final 42 121 4194304 4194303:52,1:00",[])):
            with self.assertRaises(AssertionError):parse("final",tree,rows)
    def test_replay_wrong_actor_and_invalid_envelopes_refused(self):
        for kw in (dict(n="2"*32),dict(principal=501),dict(principal=399),dict(child=raw(pid=399)),dict(child=raw(uid=1000))):
            with self.assertRaises(AssertionError):parse("quiet","TREE quiet EMPTY",[],None,None,**kw)
        for s in ("Broadcast completed: result=0\n",broadcast("TREE quiet EMPTY",[])*2):
            with self.assertRaises(AssertionError):gate.parse(s,N,CTX,BODY,[], "quiet",None,None)
    def test_bounded_canonical_encoding_cannot_claim_unread_extent(self):
        for bits in ("4194305:52","2:52,4194302:52","042:52","0:52","1:xx","5:00,4194299:52"):
            with self.assertRaises(AssertionError):parse("final","TREE final 42 121 4194304 "+bits,[])
    def test_only_same_stage_inode_can_be_published(self):
        a=parse("stage","TREE stage 42 121 8192 8192:52",[row()])
        b=parse("final","TREE final 42 121 4194304 4194304:52",[])
        gate.same_install(a,b)
        replaced=parse("final","TREE final 42 122 4194304 4194304:52",[])
        with self.assertRaises(AssertionError):gate.same_install(a,replaced)

if __name__=="__main__":unittest.main(verbosity=2)
