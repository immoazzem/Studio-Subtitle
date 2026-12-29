#!/usr/bin/env python3
"""Exact disposable debug build; reuse pinned reader transform and fixture-only origins."""
import reader_prepare as reader
REF="refs/heads/qa/private-generation-retire"

def main():
    reader.REF=REF
    reader.main()

if __name__=="__main__": main()
