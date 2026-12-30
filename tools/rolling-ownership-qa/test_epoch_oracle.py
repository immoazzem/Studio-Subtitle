"""Strict independent page parser and synthetic content parity controls."""
import hashlib, struct, unittest, uuid
from epoch_journey import MAX, ZERO, body, parse_page, parse_intent, parse_permit, sha, stamp
from test_banks import body as host_body

class PageOracle(unittest.TestCase):
    def make(self,epoch=2,scope=b"a"*64,size=24607,padding=0):
        rows=[b"ROLL-PAGE-1",scope,str(epoch).encode(),b"ffff9db2-a519-4d24-a294-8439ee392adc",str(size).encode(),sha(body(epoch)),b"b"*64,b"c"*64,b"d"*64,b""]
        raw=b"\n".join(rows);raw+=bytes([padding])*(480-len(raw));return raw+hashlib.sha256(raw).digest()
    def test_content_formula(self):
        for n in range(13):self.assertEqual(body(n),host_body(n))
        self.assertEqual(body(1),body(3))
    def test_valid_and_replay_key(self):
        a=self.make();p=parse_page(a,b"a"*64,0)
        self.assertEqual((p.epoch,p.size,p.key),(2,24607,sha(a)))
        self.assertNotEqual(parse_page(self.make(epoch=3),b"a"*64,1).key,p.key)
    def test_malformed_pages_hold(self):
        for a,s,i in ((b"",b"a"*64,0),(self.make()[:-1]+b"x",b"a"*64,0),(self.make(padding=1),b"a"*64,0),(self.make(),b"b"*64,0),(self.make(),b"a"*64,1),(self.make(size=MAX+1),b"a"*64,0)):
            with self.subTest(a=a[:10],i=i),self.assertRaises(AssertionError):parse_page(a,s,i)
class IntentOracle(unittest.TestCase):
    scope=b"ab"*32
    ctime=(11,22,33,44)
    uid=uuid.UUID("ffff9db2-a519-4d24-a294-8439ee392adc")
    @staticmethod
    def frame(data):
        raw=bytes(data).ljust(480,b"\x00")
        return raw+hashlib.sha256(raw).digest()
    def make(self,epoch=6,target=1,size=24607):
        return self.frame(b"ROLL-INTENT-1".ljust(16,b"\x00")+bytes.fromhex(self.scope.decode())+
            struct.pack(">qi",epoch,target)+b"p"*32+b"s"*32+b"o"*32+b"t"*32+
            struct.pack(">qqqqq",*self.ctime,size)+b"v"*32+b"b"*32+self.uid.bytes+struct.pack(">qqqqqqqq",*self.ctime,*self.ctime))
    def permit(self,intent,ctime):
        return self.frame(b"ROLL-PERMIT-1".ljust(16,b"\x00")+bytes.fromhex(self.scope.decode())+
            bytes.fromhex(intent.key.decode())+bytes.fromhex(stamp(ctime).decode()))
    def test_full_intent_and_permit_match(self):
        raw=self.make();intent=parse_intent(raw,self.scope)
        self.assertEqual((intent.epoch,intent.target,intent.size,intent.old_body_stamp,intent.nonce,intent.key),
            (6,1,24607,self.ctime,str(self.uid).encode(),sha(raw)))
        parse_permit(self.permit(intent,self.ctime),self.scope,intent,self.ctime)
    def test_corrupt_wrong_epoch_bank_and_noncanonical_padding_hold(self):
        raw=self.make();bad_padding=bytearray(raw[:480]);bad_padding[400]=1
        for wrong in (b"",raw[:-1],raw[:-1]+b"x",self.make(target=0),self.make(epoch=-1),self.make(size=MAX+1),self.frame(bad_padding)):
            with self.subTest(wrong=wrong[:10]),self.assertRaises(AssertionError):parse_intent(wrong,self.scope)
        with self.assertRaises(AssertionError):parse_intent(raw,b"cd"*32)
    def test_wrong_copied_and_torn_permit_hold(self):
        intent=parse_intent(self.make(),self.scope);raw=self.permit(intent,self.ctime)
        for wrong,ctime in ((b"",self.ctime),(raw[:-1],self.ctime),(raw,(11,22,33,45)),(raw[:-1]+b"x",self.ctime)):
            with self.subTest(ctime=ctime),self.assertRaises(AssertionError):parse_permit(wrong,self.scope,intent,ctime)

if __name__=="__main__":unittest.main()
