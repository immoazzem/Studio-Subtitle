"""Strict independent page parser and synthetic content parity controls."""
import hashlib, unittest
from epoch_journey import MAX, ZERO, body, parse_page, sha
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
if __name__=="__main__":unittest.main()
