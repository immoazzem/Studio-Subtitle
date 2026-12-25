package com.studiosubtitle

import org.junit.Test

class StudioCpuTopologyTest {
    @Test fun sparseIdsRestrictedCountersAndBounds() = StudioCpuTopologyFixture.sparseAndRestricted()
    @Test fun perCoreKernelTickDeltasAndGuestAccounting() = StudioCpuTopologyFixture.deltasAndDenominator()
    @Test fun hotplugAndMissingEvidenceNeverBecomePercentages() = StudioCpuTopologyFixture.hotplugAndMissingEvidence()
    @Test fun autoCadenceAccountsForTimeSpentSampling() = StudioCpuTopologyFixture.cadence()
}
