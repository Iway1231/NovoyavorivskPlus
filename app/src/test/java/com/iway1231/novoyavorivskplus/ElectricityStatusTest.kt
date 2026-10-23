package com.iway1231.novoyavorivskplus

import org.junit.Assert.assertEquals
import org.junit.Test

class ElectricityStatusTest {
    @Test fun plannedScheduleWithoutActualStatusIsUnknown() {
        assertEquals(ElectricityState.UNKNOWN, evaluateElectricityState())
    }

    @Test fun actualApiStatusIsUsedOnlyWhenExplicitlyProvided() {
        assertEquals(ElectricityState.ON, evaluateElectricityState("ON"))
        assertEquals(ElectricityState.OFF, evaluateElectricityState("OFF"))
    }

    @Test fun missingApiDataIsUnknown() {
        assertEquals(ElectricityState.UNKNOWN, evaluateElectricityState(null))
    }
}
