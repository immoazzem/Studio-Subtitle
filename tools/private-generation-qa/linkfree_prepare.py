#!/usr/bin/env python3
"""Pinned disposable x86_64 debug overlay plus read-only creation witness.
No tracked app source/native payload changes and no download or model origin.
"""
import argparse
import hashlib
import os
from pathlib import Path
import struct
import subprocess
import reader_prepare as reader

REF="refs/heads/qa/private-retirement-linkfree"
WITNESS_SHA="3b903c319ce5a76f03d8c2fcf578693172b36a1460ea7d99a28dec08d12a5e93"
Q=reader.prior.QA
ROOT=reader.prior.ROOT
R=reader.prior.previous.require

def build_helper(target):
    witness=ROOT/"tools/model-creation-witness-qa/witness.c"
    wrapper=Q/"qualified_creation.c"
    helper=Q/"QualifiedCreation.java"
    dst=target/reader.prior.DEBUG/helper.name
    R(witness.is_file() and not witness.is_symlink() and
      hashlib.sha256(witness.read_bytes()).hexdigest()==WITNESS_SHA,
      "Exact prior read-only creation witness required")
    R(wrapper.is_file() and not wrapper.is_symlink() and helper.is_file() and
      not helper.is_symlink() and not dst.exists(),"Unexpected creation witness overlay")
    raw=helper.read_bytes()
    R(b"http://" not in raw and b"https://" not in raw,"Unexpected helper origin")
    dst.write_bytes(raw)
    out=target/"app/src/debug/jniLibs/x86_64/libqa_creationprobe.so"
    R(not out.parent.exists(),"Expected absent disposable QA library directory")
    out.parent.mkdir(parents=True)
    sdk=Path(os.environ["ANDROID_HOME"])
    # Prefer the exact NDK used by the successful prior witness CI. The
    # project's declared revision is also allowed if that is what is installed.
    # Never request a download or choose an unreviewed "latest" compiler.
    cc=None
    for rev in ("30.0.16248370","27.2.12479018"):
        ndk=sdk/"ndk"/rev
        candidate=ndk/"toolchains/llvm/prebuilt/linux-x86_64/bin/x86_64-linux-android30-clang"
        if candidate.is_file() and os.access(candidate,os.X_OK):
            props=(ndk/"source.properties").read_text()
            revisions=[line.split("=",1)[1].strip() for line in props.splitlines()
                if line.split("=",1)[0].strip()=="Pkg.Revision" and "=" in line]
            R(revisions==[rev],"Unexpected NDK source revision")
            print("Pinned preinstalled NDK:",props.strip(),flush=True)
            cc=candidate
            break
    R(cc is not None,"One reviewed preinstalled NDK compiler required")
    subprocess.run([str(cc),"--version"],check=True)
    subprocess.run([str(cc),"-std=c11","-Wall","-Wextra","-Werror","-O2","-fPIC","-shared",
       "-Wl,-z,max-page-size=16384",str(wrapper),"-ldl","-o",str(out)],check=True)
    b=out.read_bytes()
    R(64<=len(b)<=512*1024 and b[:6]==b"\x7fELF\x02\x01" and
      struct.unpack_from("<H",b,18)[0]==62,"Unexpected qualified creation JNI binary")
    print("Disposable x86_64 read-only creation witness (no model JNI):",len(b),"bytes",flush=True)

def main():
    p=argparse.ArgumentParser()
    p.add_argument("destination",type=Path)
    a=p.parse_args()
    reader.prior.REF=REF
    ref=reader.prior.source()
    reader.prior.prepare(a.destination,ref)
    target=a.destination.resolve()
    reader.changes(target)
    build_helper(target)

if __name__=="__main__":
    main()
