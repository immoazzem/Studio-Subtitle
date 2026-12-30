"""Independent host acceptance of raw app-context reads and a real DownloadManager query.
Only a small, fixed neutral fixture is permitted. Neither printf text nor a successful
broadcast suffices: distinct PIDs, original random bytes, both inode identities and the
wrong-name ENOENT must all qualify before any absence or publication is credited.
"""
import base64, hashlib, json, re, uuid
from dataclasses import dataclass
import volume_witness as volume

TOTAL=4194304
OFFER=589824
NAME="qa-retirement-provider.bin"
URL="http://127.0.0.1:37371/retirement-provider"
PIN="342928e7f6607489ad263aa27da11204fabc837f9a545cdf2cf7c3679ae900ef"

@dataclass(frozen=True)
class Evidence:
    process:int
    reader:int
    identity:tuple
    size:int
    prefix:int
    count:int
    digest:str

def unpack(s):
    assert 0<len(s)<=8192 and re.fullmatch(r"[A-Za-z0-9_-]+",s)
    b=base64.b64decode(s+"="*(-len(s)%4),altchars=b"-_",validate=True)
    assert base64.urlsafe_b64encode(b).decode().rstrip("=")==s
    return b.decode("ascii")

def parse(output,nonce,c,challenge,default_pids,mode,token,row_id):
    assert c.mounted and re.fullmatch(r"[0-9a-f]{32}",nonce)
    assert mode in ("quiet","stage","final") and len(output)<16000
    reports=[line.rstrip("\r") for line in output.splitlines() if line.startswith("Broadcast completed:")]
    assert len(reports)==1,"missing or duplicate ordered-broadcast acknowledgement: "+str(reports)[:180]
    m=re.fullmatch(r'Broadcast completed: result=47, data="([a-f0-9]{32})\|([1-9][0-9]*)\|([A-Za-z0-9_-]+)\|([A-Za-z0-9_-]+)"',reports[0])
    assert m and m[1]==nonce,"unqualified or stale stage reply: "+reports[0][:180]
    proc=int(m[2]);native=unpack(m[3]).splitlines()
    assert len(native)==2,"incomplete native read"
    reader=volume.positive(native[0],c,challenge)
    excluded={c.pid,*map(int,default_pids)}
    assert proc not in excluded and reader not in excluded and proc!=reader
    rows=json.loads(unpack(m[4]));assert type(rows) is list
    if mode=="quiet":
        assert token is None and row_id is None and rows==[] and native[1]=="TREE quiet EMPTY"
        return Evidence(proc,reader,(),0,0,0,"")
    assert type(token) is str and str(uuid.UUID(token))==token and type(row_id) is int and row_id>0
    full=re.fullmatch(r"TREE (stage|final) ([1-9][0-9]*) ([1-9][0-9]*) ([1-9][0-9]*) ((?:[1-9][0-9]*:[0-9a-f]{2},?)+)",native[1])
    assert full and full[1]==mode
    dev,ino,n=map(int,full.groups()[1:4])
    assert (dev,ino) not in (c.ids[:2],c.ids[2:]) and dev==c.ids[0] and 0<n<=TOTAL
    encoded=full[5].split(",")
    assert len(encoded)<=96
    b=bytearray();prior=None
    for item in encoded:
        match=re.fullmatch(r"([1-9][0-9]{0,6}):([0-9a-f]{2})",item)
        assert match
        count=int(match[1]);byte=int(match[2],16)
        assert byte!=prior and count<=n-len(b)
        b.extend(bytes([byte])*count);prior=byte
    assert len(b)==n
    digest=hashlib.sha256(b).hexdigest()
    if mode=="final":
        assert rows==[] and n==TOTAL and digest==PIN and b==b"R"*TOTAL,"full independent provider read differs"
        return Evidence(proc,reader,(dev,ino),n,n,0,digest)
    assert len(rows)==1 and type(rows[0]) is dict
    r=rows[0]
    assert set(r)==set("id status count total uri local description".split())
    assert all(type(r[k]) is int for k in ("id","status","count","total"))
    assert (r["id"],r["status"],r["total"])==(row_id,2,TOTAL) and 0<r["count"]<=OFFER
    assert (r["uri"],r["local"],r["description"])==(URL,"file://"+c.selected+"/"+NAME+"."+token+".part",
        "Download continues if you leave the app. Ref: "+token),"binder row did not identify the exact issued request"
    leading=len(b)-len(b.lstrip(b"R"))
    assert 4096<=leading<=OFFER and b[leading:]==b"\x00"*(n-leading),"observed live stage does not match supplied prefix and actual zero tail"
    return Evidence(proc,reader,(dev,ino),n,leading,r["count"],digest)

def same_install(stage,final):
    assert stage.identity==final.identity and stage.size>0 and final.size==TOTAL and final.digest==PIN,"publication replaced the staged inode"
