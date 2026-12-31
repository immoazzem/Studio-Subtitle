"""Independent host oracle negative controls with bounded synthetic gzip fixtures."""
from dataclasses import replace
import gzip
import hashlib
import json
from pathlib import Path
import tempfile
import threading
import time
import unittest
import urllib.error
import urllib.request

import roundtrip_peer as q


def pin(raw,compressed):
    return q.Pin(len(compressed),hashlib.sha256(compressed).hexdigest(),
                 len(raw),hashlib.sha256(raw).hexdigest())


def journal(rows):
    return ("<map>"+"".join(f'<long name="{name}" value="{id}"/>' for name,id in rows.items())+"</map>").encode()


def snapshot(specs):
    data=[]
    for i,(name,p) in enumerate(specs.items()):
        url=q.ORIGIN+"/models/"+name
        data.append(dict(id=i+11,name=name,url=url,uri=url,status=2 if not i else 1,bytes=16 if not i else 0,
          total=p.size if not i else -1,local="file://"+q.APP_ROOT+name+".part" if not i else None,
          description=q.DESCRIPTION,journalId=i+11,stageDev=20 if not i else 0,stageIno=40 if not i else 0))
    return {"rows":data}


class RoundtripTests(unittest.TestCase):
    def setUp(self):
        self.temp=tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root=Path(self.temp.name)
        self.specs={}
        self.bodies={}
        for i,name in enumerate(q.SPECS):
            raw=bytes(range(256))*(2+i)
            body=gzip.compress(raw,mtime=0)
            (self.root/name).write_bytes(body)
            self.bodies[name]=body
            self.specs[name]=pin(raw,body)
        self.ids={n:i+11 for i,n in enumerate(self.specs)}
        first,second=self.specs
        self.offers={first:q.Offered(1,64,held=True),second:q.Offered()}
    def verify(self, data=None, j=None, offers=None):
        return q.verify_held(json.dumps(snapshot(self.specs) if data is None else data).encode(),
                            journal(self.ids) if j is None else j,
                            self.offers if offers is None else offers,self.specs,64)
    def test_exact_pins_including_actual_gzip_contents_and_backup_names(self):
        self.assertEqual(set(q.verify_pair(self.root,self.specs,exact=True)),set(self.specs))
        extra=self.root/"unexpected"
        extra.write_bytes(b"other")
        with self.assertRaises(AssertionError):q.verify_pair(self.root,self.specs,exact=True)
        extra.unlink()
        n=next(iter(self.specs))
        wrong=self.specs.copy();wrong[n]=replace(wrong[n],raw_sha="0"*64)
        with self.assertRaises(AssertionError):q.verify_pair(self.root,wrong,exact=True)
        (self.root/n).write_bytes(b"wrong")
        with self.assertRaises((AssertionError,gzip.BadGzipFile)):q.verify_pair(self.root,self.specs,exact=True)
    def test_actual_row_and_pending_sibling_pass(self):
        self.assertEqual(self.verify()["journal"],self.ids)
        data=snapshot(self.specs)
        second=data["rows"][1]
        second.update(status=2,total=self.specs[second["name"]].size,local="file://"+q.APP_ROOT+second["name"]+".part",bytes=8,stageDev=20,stageIno=41)
        offers=self.offers.copy();offers[second["name"]]=q.Offered(1,64,held=True)
        self.assertEqual(self.verify(data,offers=offers)["journal"],self.ids)
    def test_wrong_id_source_total_uri_counter_or_type_rejected(self):
        for name,value in (("id",0),("id",99),("journalId",12),("url","http://bad"),("uri","https://wrong"),
          ("local","file:///wrong"),("description","fake"),("status",8),("bytes",65),("bytes",True),
          ("total",0),("stageDev",0),("stageIno",False)):
            data=snapshot(self.specs);data["rows"][0][name]=value
            with self.subTest(name=name,value=value),self.assertRaises(AssertionError):self.verify(data)
    def test_missing_or_extra_journal_rows_and_no_live_evidence_rejected(self):
        for j in (journal({}),journal({"bogus":11}),journal({**self.ids,"extra":13}),journal({n:11 for n in self.specs}),
                  b'<map><long name="x" value="-2"/></map>',b'<map><long name="x" value="1"/><long name="x" value="2"/></map>'):
            with self.subTest(j=j),self.assertRaises(AssertionError):self.verify(j=j)
        data=snapshot(self.specs);data["rows"][0]["bytes"]=0
        with self.assertRaises(AssertionError):self.verify(data)
        data=snapshot(self.specs);data["rows"][1]["bytes"]=1
        with self.assertRaises(AssertionError):self.verify(data)
    def test_fabricated_offer_and_duplicate_marker_rejected(self):
        first=next(iter(self.specs))
        for offer in (q.Offered(),q.Offered(1,8),q.Offered(2,64,held=True),q.Offered(1,64,held=False),
                      q.Offered(1,64,held=True,complete=True)):
            offers=self.offers.copy();offers[first]=offer
            with self.subTest(offer=offer),self.assertRaises(AssertionError):self.verify(offers=offers)
        with self.assertRaises(AssertionError):q.strict_json(b'{"rows":[],"rows":[]}')
    def test_peer_holds_and_serves_exact_two_single_responses(self):
        with q.Peer(self.root,self.specs,prefix=64) as peer:
            results={}
            errors=[]
            def fetch(name):
                try:
                    with urllib.request.urlopen(f"http://127.0.0.1:{peer.port}/models/{name}",timeout=10) as response:
                        results[name]=response.read()
                except Exception as exc:errors.append(exc)
            workers=[threading.Thread(target=fetch,args=(n,)) for n in self.specs]
            for t in workers:t.start()
            q.wait_until(lambda:all(r.held for r in peer.snapshot().values()),5,"not held")
            self.assertFalse(results)
            self.assertTrue(all(r.count==64 and not r.complete for r in peer.snapshot().values()))
            peer.release.set()
            for t in workers:t.join(10)
            self.assertFalse(errors)
            self.assertEqual(results,self.bodies)
            q.wait_until(lambda:all(r.complete and not r.active for r in peer.snapshot().values()),5,"not complete")
            self.assertEqual(len(peer.assert_complete()),2)
    def test_device_proof_grant_negatives_distinct_japanese_jobs_and_final_link(self):
        logs=[
            "TINYASR_SAF_TREE_GRANTED id=primary:Download/StudioTinyASRQA read=true write=true confirmationClicked=true",
            "TINYASR_ROUNDTRIP_JAPANESE label=before-restore project=first cues=1 text=今日天気",
            "TINYASR_SAF_NEGATIVE_RESTORE index=0 error=1 file(s) not restored. supported model size or name",
            "TINYASR_SAF_NEGATIVE_RESTORE index=1 error=1 file(s) not restored. supported model size or name",
            "TINYASR_SAF_NEGATIVE_RESTORE index=2 error=1 file(s) not restored. failed model verification",
            "TINYASR_ROUNDTRIP_JAPANESE label=after-restore project=second cues=2 text=明日図書館",
            "TINYASR_DOWNLOAD_SAF_ROUNDTRIP_PASS original=first restored=second modelCount=2 files=[ja.tzf.gz, silero_vad.onnx.gz]",
        ]
        self.assertEqual(q.verify_device_markers(logs),["first","second"])
        for i in range(len(logs)):
            with self.subTest(i=i), self.assertRaises(AssertionError):q.verify_device_markers(logs[:i]+logs[i+1:])
        for i,bad in ((0,logs[0].replace("write=true","write=false")),(4,logs[4].replace("index=2","index=1")),
                      (5,logs[5].replace("project=second","project=first")),(5,logs[5].replace("明日図書館","hello")),
                      (6,logs[6].replace("restored=second","restored=wrong"))):
            with self.subTest(i=i,bad=bad),self.assertRaises(AssertionError):q.verify_device_markers(logs[:i]+[bad]+logs[i+1:])
    def test_range_wrong_source_and_duplicate_requests_fail_closed(self):
        first=next(iter(self.specs))
        for path,headers in (("/other",{}),("/models/"+first,{"Range":"bytes=0-"})):
            with q.Peer(self.root,self.specs,prefix=64) as peer:
                with self.assertRaises(urllib.error.HTTPError):
                    urllib.request.urlopen(urllib.request.Request(f"http://127.0.0.1:{peer.port}"+path,headers=headers),timeout=5)
                with self.assertRaises(AssertionError):peer.snapshot()
        with q.Peer(self.root,self.specs,prefix=64) as peer:
            peer.release.set()
            url=f"http://127.0.0.1:{peer.port}/models/{first}"
            with urllib.request.urlopen(url,timeout=5) as response:self.assertEqual(response.read(),self.bodies[first])
            with self.assertRaises(urllib.error.HTTPError):urllib.request.urlopen(url,timeout=5)
            with self.assertRaises(AssertionError):peer.snapshot()

    def test_wire_positive_exact_suffix_with_each_strong_header_and_separate_counts(self):
        with q.Peer(self.root,self.specs,prefix=64) as peer:
            peer.release.set()
            def read(name,headers=None):
                req=urllib.request.Request(f"http://127.0.0.1:{peer.port}/models/{name}",headers=headers or {})
                with urllib.request.urlopen(req,timeout=8) as r:
                    data=r.read()
                    self.assertEqual(len(data),int(r.getheader("Content-Length")))
                    self.assertEqual(r.getheader("ETag"),'"'+self.specs[name].sha+'"')
                    result=(r.status,r.getheader("Content-Range"),data)
                q.wait_until(lambda:not peer.snapshot()[name].active,3,"peer still active")
                return result
            for n,body in self.bodies.items():
                self.assertEqual(read(n),(200,None,body))
            name=next(iter(self.specs));p=self.specs[name];body=self.bodies[name]
            tag='"'+p.sha+'"'
            for offset,key,explicit in ((65,"If-Match",False),(109,"If-Range",True)):
                headers={"Range":"bytes="+str(offset)+"-"+(str(p.size-1) if explicit else ""),key:tag}
                self.assertEqual(read(name,headers),(206,f"bytes {offset}-{p.size-1}/{p.size}",body[offset:]))
            rows=peer.assert_complete()
            self.assertEqual(rows[name].count,p.size)
            self.assertEqual(rows[name].wire,3*p.size-65-109)
            self.assertEqual((rows[name].requests,rows[name].resumes,rows[name].last_start),(3,2,109))
            req=[e for e in peer.trace if e["kind"]=="request" and e["requestedOffset"] is not None]
            self.assertEqual([e["requestedOffset"] for e in req],[65,109])
            self.assertEqual([(e["ifMatch"],e["ifRange"]) for e in req],[([tag],[]),([],[tag])])
            q.wait_until(lambda:sum(e["kind"]=="socket_closed" for e in peer.trace)==4,3,"missing real closes")
            for e in req:
                self.assertEqual([a["kind"] for a in peer.trace if a["connection"]==e["connection"]],
                                 ["socket_open","request","response","body_offered","socket_closed"])

    def test_qualify_only_previous_in_bounds_strong_exact_conditional_suffix(self):
        name=next(iter(self.specs));pin=self.specs[name];tag='"'+pin.sha+'"'
        row=q.Offered(requests=1,count=96,held=True,wire=96)
        suffix=["bytes=64-"]
        self.assertEqual(q.select_span(pin,row,suffix,[tag],[tag],True),(64,pin.size))
        bad=[
            (row,suffix,[],[],True), (row,suffix,["W/"+tag],[],True), (row,suffix,[],["*"],True),
            (row,suffix,['"wrong"'],[tag],True), (row,suffix,[],[tag,tag],True),
            (row,suffix+suffix,[tag],[],True), (row,suffix,[tag],[tag+", "+tag],True),
            (row,["bytes=064-"],[tag],[],True), (row,["bytes=0-"],[tag],[],True),
            (row,["bytes=-7"],[tag],[],True), (row,["bytes=64-70"],[tag],[],True),
            (row,["bytes=64-9999"],[tag],[],True), (row,["bytes=64-70,80-90"],[tag],[],True),
            (row,["bytes=97-"],[tag],[],True), (row,[f"bytes={pin.size}-"],[tag],[],True),
            (row,suffix,[tag],[],False), (replace(row,held=False),suffix,[tag],[],True),
            (replace(row,requests=0),suffix,[tag],[],True), (replace(row,last_start=65),suffix,[tag],[],True),
            (replace(row,resumes=2),suffix,[tag],[],True), (replace(row,active=True),suffix,[tag],[],True),
            (row,[],[],[],True), (q.Offered(),[],[],[tag],True),
        ]
        for case in bad:
            with self.subTest(case=case),self.assertRaises(q.Refused):
                q.select_span(pin,*case)

    def test_wire_missing_validator_fails_without_serving_any_suffix_and_records_path(self):
        name=next(iter(self.specs));url_path="/models/"+name
        with q.Peer(self.root,self.specs,prefix=64) as peer:
            peer.release.set()
            url=f"http://127.0.0.1:{peer.port}"+url_path
            with urllib.request.urlopen(url,timeout=5) as r:self.assertEqual(r.read(),self.bodies[name])
            q.wait_until(lambda:not peer.snapshot()[name].active,3,"response active")
            with self.assertRaises(urllib.error.HTTPError) as c:
                urllib.request.urlopen(urllib.request.Request(url,headers={"Range":"bytes=64-"}),timeout=5)
            self.assertEqual(c.exception.code,412)
            obs=[e for e in peer.trace if e["kind"]=="request"][-1]
            self.assertEqual([obs[k] for k in ("path","range","ifRange","ifMatch","requestedOffset")],
                             [url_path,["bytes=64-"],[],[],64])
            denials=[e for e in peer.trace if e["kind"]=="refused"]
            self.assertEqual([(e["connection"],e["offered"]) for e in denials],[(obs["connection"],0)])
            self.assertEqual(peer.rows[name].wire,len(self.bodies[name]))
            with self.assertRaises(AssertionError):peer.assert_complete()

    def test_wire_rejects_wrong_authority_for_known_path(self):
        name=next(iter(self.specs))
        with q.Peer(self.root,self.specs,prefix=64) as peer:
            req=urllib.request.Request(f"http://127.0.0.1:{peer.port}/models/{name}",headers={"Host":"nothere.invalid"})
            with self.assertRaises(urllib.error.HTTPError) as c:urllib.request.urlopen(req,timeout=5)
            self.assertEqual(c.exception.code,421)
            self.assertEqual(peer.rows[name].wire,0)

    def test_real_settlement_requires_same_issued_rows_cleared_and_present_correct_final_paths(self):
        witness=self.verify()
        data={"previous":self.ids,"remaining":[],"installed":{
            n:{"path":q.APP_ROOT+n,"size":p.size,"dev":20,"ino":40+i}
            for i,(n,p) in enumerate(self.specs.items())}}
        def check(d,j=b"<map/>"):
            return q.verify_settlement(json.dumps(d).encode(),witness,j,self.specs)
        self.assertEqual(check(data),data)
        for bad in ({**data,"previous":{}},{**data,"remaining":[11]},{**data,"installed":{}},{**data,"extra":1}):
            with self.assertRaises(AssertionError):check(bad)
        with self.assertRaises(AssertionError):check(data,journal(self.ids))
        n=next(iter(self.specs))
        for key,value in (("path",q.APP_ROOT+n+".part"),("dev",0),("ino",True),("ino",48),("size",3)):
            broken=json.loads(json.dumps(data))
            broken["installed"][n][key]=value
            with self.assertRaises(AssertionError):check(broken)

    def test_adb_installed_readback_uses_bounded_final_device_paths_and_refuses_changed_bytes(self):
        from types import SimpleNamespace
        from unittest.mock import patch
        names=list(self.specs)
        remote=dict(self.bodies)
        def adb(*cmd,**kw):
            args=list(cmd)
            self.assertEqual(args[:4],["shell","-T","run-as",q.PACKAGE])
            if args[4:]==["ls","-1A",q.APP_ROOT]:out="\n".join(names)+"\n"
            else:
                self.assertEqual(args[4:7],["stat","-c","%f:%s:%d:%i"])
                name=next(n for n in names if q.APP_ROOT+n==args[7])
                out=f"81b0:{len(remote[name])}:22:{400+names.index(name)}\n"
            return SimpleNamespace(stdout=out.encode())
        def read(args,**kw):
            self.assertEqual(args[:7],["adb","shell","-T","run-as",q.PACKAGE,"head","-c"])
            name=next(n for n in names if q.APP_ROOT+n==args[8])
            self.assertEqual(int(args[7]),self.specs[name].size+1)
            kw["stdout"].write(remote[name])
            return SimpleNamespace(stderr=b"")
        with patch.object(q,"adb",adb),patch.object(q.subprocess,"run",read):
            self.assertEqual(q.app_readback(self.root/"from-device",self.specs),q.verify_pair(self.root,self.specs))
            remote[names[0]]=b"!"*(len(remote[names[0]])-1)
            with self.assertRaises(AssertionError):q.app_readback(self.root/"wrong-size",self.specs)
            remote[names[0]]+=b"!"
            with self.assertRaises((gzip.BadGzipFile,AssertionError)):
                q.app_readback(self.root/"same-size-corrupt",self.specs)



if __name__=="__main__":
    unittest.main(verbosity=2)
