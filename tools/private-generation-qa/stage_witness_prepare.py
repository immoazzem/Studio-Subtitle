#!/usr/bin/env python3
"""Same pinned disposable build; exact stage diagnostic branch only."""
import retirement_prepare as previous
REF="refs/heads/qa/private-retirement-stage-witness"

def main():
    previous.REF=REF
    previous.main()

if __name__=="__main__":main()
