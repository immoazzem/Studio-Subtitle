#!/usr/bin/env python3
"""Replay the exact predecessor journey with a read-only pre-teardown witness."""
from retirement_journey import main
from stage_witness_preflight import source
from failure_readback import FailureWitness

if __name__=="__main__":main(witness_factory=FailureWitness,source_guard=source)
