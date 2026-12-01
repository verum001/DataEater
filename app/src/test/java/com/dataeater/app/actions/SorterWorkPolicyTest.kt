package com.dataeater.app.actions

import org.junit.Assert.*
import org.junit.Test

class SorterWorkPolicyTest {
    @Test fun normalConditionsPermitBoundedWork() { assertNull(SorterWorkPolicy.stopReason(60,false,330,0,false));assertEquals(180_000L,SorterWorkPolicy.MAX_RUN_MS);assertTrue(SorterWorkPolicy.PAUSE_MS>=2_000) }
    @Test fun heatStopsEvenWhileCharging() { assertNotNull(SorterWorkPolicy.stopReason(90,true,400,0,false));assertNotNull(SorterWorkPolicy.stopReason(90,true,330,2,false)) }
    @Test fun lowBatteryAndBatterySaverStopWork() { assertNotNull(SorterWorkPolicy.stopReason(20,false,330,0,false));assertNull(SorterWorkPolicy.stopReason(20,true,330,0,false));assertNotNull(SorterWorkPolicy.stopReason(90,true,330,0,true)) }
}
