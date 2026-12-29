#!/usr/bin/env python3
"""Build only a disposable debug copy of the pinned Studio tree. Real model URLs remain blocked."""
import hashlib
import sys
from pathlib import Path

import adapter_prepare as prior
REF="refs/heads/qa/private-active-reader"
P=prior.previous
SPEECH=Path("app/src/main/java/com/studiosubtitle/StudioSpeechFiles.kt")
CONTROLLER=prior.DEBUG/"StudioOwnedFixtureController.kt"
FACTORY=prior.DEBUG/"StudioOwnedFixtureFactory.kt"
TARGETS={
    SPEECH:"7b13768595edb11c93fde73a66b356f26b5efe1ca821529843c7118d67ae16f9",
    FACTORY:"62cc055f9f66c4afa74a3e468311dc07cf678f9cef07cc0471a0720379d081c6",
}
EXTRA=("QaReadPump.java","QaReadSelection.kt","QaReaderLanes.kt","QaRetireAction.kt")
def rep(s,a,b):
    if s.count(a)!=1:raise ValueError("Missing or ambiguous disposable source anchor: "+a[:70])
    return s.replace(a,b)
def speech(s):
    s=rep(s,'check: ()->Unit, progress:(Long,Long)->Unit): Held {','check: ()->Unit, singleQaFd: Boolean = false, progress:(Long,Long)->Unit): Held {')
    point='''                ParcelFileDescriptor.AutoCloseInputStream(ParcelFileDescriptor.dup(fd.fileDescriptor)).use { stream ->
                    VerifiedModelCopy.verify(stream,pin.bytes,pin.sha,check,progress)
                }'''
    s=rep(s,point,'''                // QA-only: the actual verifier and the debug consumer borrow the very same fd.
                if (singleQaFd) VerifiedModelCopy.verify(QaFdInput(fd.fileDescriptor),pin.bytes,pin.sha,check,progress)
                else '''+point.lstrip())
    s=rep(s,'check:()->Unit, report:(String,Float?)->Unit, use:suspend','check:()->Unit, report:(String,Float?)->Unit, qaActive: QaReadSelection? = null, use:suspend')
    s=rep(s,'val dir=leaseDir(cache);val held=ArrayList<Held>()','val dir=leaseDir(cache);val held=ArrayList<Held>()\n        var qaLease: PrivateGenerations.ReadLease<Held>? = null')
    marker='                for(location in locations(primary,legacy,pin)) {'
    s=rep(s,marker,'''                var selectedDigest: String? = null
                if (qaActive != null) {
                    require(pins.size == 1 && pin === QaReadSelection.logical)
                    qaLease=qaActive.acquire(PrivateGenerations.Opener { path, size, sha ->
                        val actual=pin.copy(name=path.fileName.toString(),bytes=size,sha=sha)
                        open(path.parent.toFile(),actual,check,true) { n,total ->
                            report("Checking active QA generation",n.toFloat()/total)
                        }.also { selectedDigest=sha }
                    })
                    opened=checkNotNull(qaLease).value()
                } else '''+marker.strip())
    s=rep(s,'                held+=h\n','                held+=h\n                if(qaActive!=null) qaActive.bind(h.fd,checkNotNull(selectedDigest))\n')
    s=rep(s,'            try { cleanup(dir) } finally { held.asReversed().forEach{it.close()} }','''            qaActive?.clear()
            try { cleanup(dir) } finally {
                // The lease closes the verified FD and then releases the retirement fence.
                // Preserve the normal model cleanup route when no QA lease was acquired.
                if (qaLease != null) checkNotNull(qaLease).close()
                else held.asReversed().forEach{it.close()}
            }''')
    return s
def changes(target):
    for path,sha in TARGETS.items():
        P.require(hashlib.sha256((target/path).read_bytes()).hexdigest()==sha,'Not the pinned reader/control '+str(path))
    a=target/SPEECH;a.write_text(speech(a.read_text()))
    c=target/CONTROLLER;c.write_text(rep(c.read_text(),'    private val worker = OwnedFixtureWorker(ctx)','    val readers = QaReaderLanes(ctx.applicationContext,prefs)\n    val retirement = QaRetireAction(ctx.applicationContext,prefs)\n    private val worker = OwnedFixtureWorker(ctx)'))
    f=target/FACTORY;f.write_text(rep(f.read_text(),'                StudioOwnedPanel.Action.NONE -> Unit\n            }','                StudioOwnedPanel.Action.NONE -> Unit\n            }\n            if (owned is StudioOwnedFixtureController) { QaReaderControls(owned.readers); QaRetireControl(owned.retirement) }'))
    for name in EXTRA:
        src=prior.QA/name; dest=target/prior.DEBUG/name
        P.require(src.is_file() and not dest.exists() and not src.is_symlink(),'Unexpected QA reader source')
        data=src.read_bytes(); P.require(b'http://' not in data and b'https://' not in data,'QA reader introduced a network origin')
        dest.write_bytes(data)
    print("Disposable only: one opt-in model in the real StudioSpeechFiles.withModels path; normal model dispatch unchanged",flush=True)
def main():
    import argparse
    p=argparse.ArgumentParser();p.add_argument("destination",type=Path)
    a=p.parse_args()
    prior.REF=REF
    ref=prior.source()
    prior.prepare(a.destination,ref)
    changes(a.destination.resolve())
if __name__=="__main__": main()
