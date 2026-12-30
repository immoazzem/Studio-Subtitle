#!/usr/bin/env python3
import repeat_prepare as previous
REF="refs/heads/qa/private-slot-lineage-guard"
if __name__=="__main__":
    previous.REF=REF
    previous.EXTRA+=("SlotSeed.java","SlotLineage.java","SlotAction.java")
    previous.main()
