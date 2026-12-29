#!/usr/bin/env python3
"""Add exact, debug-only repeat controls to a disposable build; no app source or build artifact is published."""
from pathlib import Path
import argparse
import linkfree_prepare as prior
REF="refs/heads/qa/private-repeat-inventory-quote"
EXTRA=("RepeatFixture.java","RepeatQuote.java","RepeatTrace.java","RepeatAndroidSpace.java","RepeatAction.java")
def main():
    p=argparse.ArgumentParser();p.add_argument("destination",type=Path)
    a=p.parse_args();prior.reader.prior.REF=REF
    ref=prior.reader.prior.source()
    prior.reader.prior.prepare(a.destination,ref);target=a.destination.resolve()
    prior.reader.changes(target)
    for name in EXTRA:
        src=prior.Q/name;dst=target/prior.reader.prior.DEBUG/name
        prior.R(src.is_file() and not src.is_symlink() and not dst.exists(),"Unexpected repeat overlay")
        b=src.read_bytes();prior.R(b"http://" not in b and b"https://" not in b,"unexpected external origin")
        dst.write_bytes(b)
    prior.build_helper(target)
if __name__=="__main__":main()
