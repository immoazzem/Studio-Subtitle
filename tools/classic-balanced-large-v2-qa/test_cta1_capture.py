import stat, struct, tempfile, unittest
from pathlib import Path
from cta1_capture import encode_cta1, write_new

class CaptureTest(unittest.TestCase):
    ids=[50364,38088,1543,50414,50414,6117,3065,17010,1543,50464]
    jumps=[0,20,49,65,80,90,99]
    path=[(r,c) for r in range(6) for c in range([0,20,49,65,80,90,99][r],[0,20,49,65,80,90,99][r+1])]+[(6,99)]
    def test_exact_wire(self):
        b=encode_cta1(self.ids,-.1,.2,[.5]*6,self.path,200)
        ctl=20+len(self.ids)*4
        self.assertEqual(struct.unpack_from('<4sIII',b), (b'CTA1',ctl,6,len(self.path)))
        self.assertEqual(struct.unpack_from('<4sII',b,16),(b'CTL1',0,len(self.ids)))
        self.assertEqual(list(struct.unpack_from('<'+'I'*len(self.ids),b,36)),self.ids)
        self.assertEqual(len(b),16+ctl+6*4+len(self.path)*8)
        self.assertEqual(struct.unpack_from('<II',b,len(b)-8),(6,99))
    def test_rejections(self):
        for ids,score,p,probs,path,frames in [(self.ids,float('nan'),.2,[.5]*6,self.path,200),(self.ids,-.1,1.1,[.5]*6,self.path,200),(self.ids,-.1,.2,[.5]*5,self.path,200),(self.ids,-.1,.2,[.5]*6,self.path[1:],200),(self.ids,-.1,.2,[.5]*6,self.path[:-1],200),(self.ids,-.1,.2,[.5]*6,self.path[:2]+self.path[3:],200),(self.ids,-.1,.2,[.5]*6,self.path,3001),([1]*444,-.1,.2,[.5],[(0,0)],200)]:
            with self.subTest(ids=len(ids),frames=frames,score=score,p=p,probs=len(probs),path=len(path)):
                with self.assertRaises(ValueError): encode_cta1(ids,score,p,probs,path,frames)
    def test_absent_alignment(self):
        b=encode_cta1([],0.,.1,[],[],200)
        self.assertEqual(struct.unpack_from('<4sIII',b),(b'CTA1',20,0,0))
        self.assertEqual(struct.unpack_from('<4sII',encode_cta1([1]*444,0.,.1,[],[],200),16),(b'CTL1',1,444))
    def test_no_overwrite(self):
        with tempfile.TemporaryDirectory() as d:
            p=Path(d)/'out.cta1'; write_new(p,b'first')
            self.assertEqual(stat.S_IMODE(p.stat().st_mode),0o600)
            with self.assertRaises(FileExistsError): write_new(p,b'second')
            self.assertEqual(p.read_bytes(),b'first')
            link=Path(d)/'symlink';link.symlink_to(p)
            with self.assertRaises(FileExistsError):write_new(link,b'bad')
            self.assertEqual(p.read_bytes(),b'first')
if __name__=='__main__':unittest.main()
