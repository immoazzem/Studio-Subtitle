#!/usr/bin/env python3
"""Reuse pinned fixture-only disposable build; add no tracked app source."""
import sys
from pathlib import Path
Q=Path(__file__).resolve().parent
ROOT=Q.parents[1]
sys.path.insert(0,str(ROOT/"tools/private-generation-qa"))
import repeat_prepare as previous
REF="refs/heads/qa/rolling-terminal-intent"
def main():
    from epoch_preflight import source
    source()
    previous.REF=REF
    previous.EXTRA+=("SlotSeed.java","SlotLineage.java","SlotAction.java")
    previous.main()
    target=Path(sys.argv[1]).resolve()
    for src in (ROOT/"core/rolling-ownership/RollingBanks.java",Q/"BankAndroid.java"):
        dst=target/previous.prior.reader.prior.DEBUG/src.name
        previous.prior.R(src.is_file() and not src.is_symlink() and not dst.exists(),"Unexpected rolling bank overlay")
        raw=src.read_bytes()
        previous.prior.R(b"http://" not in raw and b"https://" not in raw,"Unexpected new origin")
        dst.write_bytes(raw)
        previous.prior.R(dst.read_bytes()==raw,"Overlay changed")
        print("Disposable rolling-bank overlay only:",src.name,flush=True)
if __name__=="__main__":main()
