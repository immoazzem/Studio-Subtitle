"""Build the throwaway instrumentation overlay only. Zero app changes are tracked.
Transform the previously tested tiny store mechanically: no weakened generation/ETag/metadata,
per-chunk proof, prefix hash, full-pin or closed-inventory check. The output consumer is called
only after each chunk's own proof; no output can skip the eventual full pin verification.
"""
from pathlib import Path
import os
assert os.getenv("GITHUB_ACTIONS")=="true" and os.getenv("GITHUB_REF") in ("refs/heads/qa/model-sqlite-scale-publication","refs/heads/qa/model-sqlite-interrupted-copy","refs/heads/qa/model-sqlite-retry-transport","refs/heads/qa/model-sqlite-retry-discard")
src=Path("tools/model-sqlite-scale-qa")
tests=Path("app/src/androidTest/java/com/studiosubtitle")
def put(path,s):
    with path.open("x") as f:
        f.write(s)
def replace(s,old,new,n=1):
    assert s.count(old)==n,(old,s.count(old))
    return s.replace(old,new)
s=Path("tools/model-sqlite-checkpoint-qa/SqlChunks.java").read_text()
s=replace(s,"final class SqlChunks {","final class ScaleChunks {")
s=replace(s,"CHUNK=4096, FIXTURE=24607, MAX_ROWS=256","CHUNK=65536, FIXTURE=33554469, MAX_ROWS=513")
s=replace(s,"FILE_ALLOWANCE=512*1024, NEED=(32L<<20)+2*FILE_ALLOWANCE",
          "FILE_ALLOWANCE=40L<<20, CANDIDATE_ALLOWANCE=36L<<20, NEED=(32L<<20)+2*FILE_ALLOWANCE+CANDIDATE_ALLOWANCE")
s=replace(s,"BETWEEN 1 AND 4096","BETWEEN 1 AND 65536",2)
s=replace(s,"Throwaway 24,607-byte, private API-35 primitive","Scaled fixture-only, private API-35 primitive")
s=replace(s,"tiny SQLite planning threshold","scaled fixture planning threshold")
s=replace(s,"static Receipt verify(SQLiteDatabase db,UUID g,BoundModelJob.Spec spec,boolean terminal)throws IOException{",
'''interface Sink { void write(byte[] chunk)throws IOException; }
    static Receipt verify(SQLiteDatabase db,UUID g,BoundModelJob.Spec spec,boolean terminal)throws IOException{
        return verifyInto(db,g,spec,terminal,null);
    }
    static Receipt verifyInto(SQLiteDatabase db,UUID g,BoundModelJob.Spec spec,boolean terminal,Sink sink)throws IOException{''')
s=replace(s,"if(pos<prefix)first.update(body);all.update(body);pos+=n;",
          "if(pos<prefix)first.update(body);all.update(body);if(sink!=null)sink.write(body);pos+=n;")
put(tests/"ScaleChunks.java",s)
gate=Path("tools/model-resume-gate-qa/CheckpointGate.java").read_text()
gate=replace(gate,"private static String single(","static String single(")
gate=replace(gate,"private static void checkHeaders(","static void checkHeaders(")
put(tests/"CheckpointGate.java","package com.studiosubtitle;\n"+gate)
for name in ("ResourceMeter.java","ScaleSeed.java","ScaleFile.java","ScaleJourney.java"):
    put(tests/name,(src/name).read_text())
# A disposable debug overlay only allows the one loopback origin. No added app permission,
# no catalog rewrite, no default backend change, and no alternate verifier injected into release.
debug=Path("app/src/debug")
config=debug/"res/xml/qa_scale_loopback.xml"
config.parent.mkdir(parents=True,exist_ok=True)
put(debug/"AndroidManifest.xml",'<manifest xmlns:android="http://schemas.android.com/apk/res/android"><application android:networkSecurityConfig="@xml/qa_scale_loopback"/></manifest>')
put(config,'<network-security-config><base-config cleartextTrafficPermitted="false"/><domain-config cleartextTrafficPermitted="true"><domain>127.0.0.1</domain></domain-config></network-security-config>')
