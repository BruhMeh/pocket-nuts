package com.brumeh.pocketnuts

import com.brumeh.pocketnuts.tdp.profileSummary
import org.junit.Assert.assertEquals
import org.junit.Test

class PerformanceSummaryTest {
    @Test fun aProfileSaysItsPresetTargetAndFanWithoutTheWordAutoTdp() {
        assertEquals("Gaming · 60 FPS", profileSummary("Gaming", 60, null))
        assertEquals("Max · 60 FPS · fan Cool", profileSummary("Max", 60, "fan Cool"))
        assertEquals("Economy", profileSummary("Economy", null, null))
    }
}
