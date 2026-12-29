#!/usr/bin/env python3
"""One ordinary fixture refresh on real files. Never touches product storage."""
import ctypes as C, hashlib,json,os,subprocess,sys,tempfile
from pathlib import Path
SO=Path(sys.argv[1]).resolve()
class Row(C.Array): _type_=C.c_int64;_length_=14
lib=C.CDLL(str(SO)); lib.cw_compare.argtypes=[C.POINTER(C.c_int64),C.POINTER(C.c_int64),C.c_int]
body=bytes((i*11+3)&255 for i in range(512)); attr='user.studio.qa.dataset'
def observe(p):
    fd=os.open(p,os.O_RDONLY|os.O_NOFOLLOW)
    try:
        r=Row();lib.cw_snapshot(fd,r)
        with os.fdopen(os.dup(fd),'rb') as stream: digest=hashlib.sha256(stream.read()).hexdigest()
        return dict(row=list(r),body=digest,label=os.getxattr(fd,attr).hex(),pid=os.getpid())
    finally:os.close(fd)
def make(p,label):
    with p.open('xb') as f:
        f.write(body);f.flush();os.setxattr(f.fileno(),attr,label,os.XATTR_CREATE);os.fsync(f.fileno())
def cold(p):return json.loads(subprocess.check_output([sys.executable,'-B',__file__,str(SO),'--read',str(p)],text=True))
def cmp(a,b,known):return lib.cw_compare(Row(*a['row']),Row(*b['row']),known)
def main():
    with tempfile.TemporaryDirectory() as root:
        a=Path(root)/'staged';b=Path(root)/'published';label=os.urandom(32)
        make(a,label);old=observe(a);a.rename(b);renamed=observe(b);reopened=cold(b)
        assert old['row']==renamed['row']==reopened['row'] and old['pid']!=reopened['pid']
        assert cmp(old,reopened,0)==0
        # A benign fixture archive restores its own descriptive label+body once.
        # It is never a production tag and there is no ownership receipt here.
        b.unlink();make(b,bytes.fromhex(old['label']));new=cold(b)
        assert old['body']==new['body']==hashlib.sha256(body).hexdigest() and old['label']==new['label']==label.hex()
        assert new['pid'] not in (old['pid'],reopened['pid'])
        assert cmp(old,new,0) in (0,2)
        print('HOST-CREATION',json.dumps(dict(original=old['row'],reopened=reopened['row'],replacement=new['row'],same_inode=old['row'][1:3]==new['row'][1:3],known=cmp(old,reopened,1),unknown_equal=cmp(old,reopened,0),new_verdict=cmp(old,new,0),bytes=len(body),pids=[old['pid'],reopened['pid'],new['pid']])))
if __name__=='__main__':
    if len(sys.argv)==4 and sys.argv[2]=='--read':print(json.dumps(observe(sys.argv[3])))
    else:main()
