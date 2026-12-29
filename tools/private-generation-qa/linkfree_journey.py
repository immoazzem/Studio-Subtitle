#!/usr/bin/env python3
"""Actual link-free retirement journey and pre-teardown failure witness."""
from retirement_journey import main
from linkfree_preflight import source
from failure_readback import FailureWitness

if __name__=="__main__":main(witness_factory=FailureWitness,source_guard=source)
