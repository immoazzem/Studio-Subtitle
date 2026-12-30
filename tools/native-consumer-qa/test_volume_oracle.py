import errno, json, unittest
from volume_witness import coordinate, positive, observation

BODY=bytes(range(48))
P="/storage/emulated/10/Android/data/com.studiosubtitle/files"
def context(**kw):
    x=dict(pid=399,uid=10123,selected=P+"/studio-models",external=P,files="/data/user/10/com.studiosubtitle/files",
           media="mounted",volume="/storage/emulated/10",primary=True,emulated=True,uuid=None,
           dirDev=42,dirIno=103,fileDev=42,fileIno=111)
    x.update(kw);return json.dumps(x)
def raw(pid=501,uid=10123,di=103,fi=111,n=48,missing=2,body=BODY):
    return "OK %d %d 42 %d 42 %d %d %d %s"%(pid,uid,di,fi,n,missing,body.hex())

class Oracle(unittest.TestCase):
    def test_accepts_mounted_secondary_user_and_exact_independent_read(self):
        c=coordinate(context(),"399",10123);self.assertTrue(c.mounted);self.assertEqual(P+"/studio-models",c.selected)
        self.assertEqual(501,positive(raw(),c,BODY))
    def test_internal_fallback_never_admits_external_provider(self):
        f="/data/user/10/com.studiosubtitle/files"
        c=coordinate(context(selected=f+"/studio/studio-models",external=None,media=None,volume=None,primary=None,emulated=None),"399",10123)
        self.assertFalse(c.mounted)
    def test_reject_wrong_context_path_or_owner(self):
        for k in ({"selected":P+"/../../studio-models"},{"external":P+"2"},{"volume":"/storage/emulated/0"},
                  {"pid":506},{"uid":1000}):
            with self.subTest(k=k),self.assertRaises(AssertionError):coordinate(context(**k),"399",10123)
    def test_byte_identity_and_separate_process_required(self):
        c=coordinate(context(),"399",10123)
        for row in (raw(pid=399),raw(uid=2000),raw(di=999),raw(fi=103),raw(n=49),raw(missing=13),raw(body=b"X"*48)):
            with self.subTest(row=row),self.assertRaises(AssertionError):positive(row,c,BODY)
    def test_kernel_error_is_not_a_positive_read_or_directory_absence(self):
        c=coordinate(context(),"399",10123)
        for op,n in (("open-dir",errno.EACCES),("open-dir",errno.ENOENT),("open-witness",errno.ENOENT)):
            self.assertEqual((False,op,n),observation(41,f"ERR {op} {n} 501 10123","",c,BODY))
        with self.assertRaises(AssertionError):observation(1,"","permission denied",c,BODY)
        with self.assertRaises(AssertionError):observation(41,"ERR open-dir 2 399 10123","",c,BODY)
    def test_reported_future_provider_must_not_come_from_unqualified_alias(self):
        c=coordinate(context(),"399",10123)
        self.assertEqual((True,"OK",0),observation(0,raw(),"",c,BODY))
        with self.assertRaises(AssertionError):observation(0,raw(fi=113),"",c,BODY)

if __name__=="__main__":unittest.main(verbosity=2)
