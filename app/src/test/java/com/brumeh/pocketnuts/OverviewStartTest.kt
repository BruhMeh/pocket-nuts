package com.brumeh.pocketnuts

import com.brumeh.pocketnuts.debloat.DebloatFilter
import com.brumeh.pocketnuts.debloat.overviewStart
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OverviewStartTest {
    @Test fun backFromTheListTheRowThatOpenedItStarts() {
        assertEquals(DebloatFilter.ALL, overviewStart(DebloatFilter.ALL, cautionShown = true, allRemoved = false))
        assertEquals(DebloatFilter.CAUTION, overviewStart(DebloatFilter.CAUTION, cautionShown = true, allRemoved = false))
    }

    @Test fun aCautionRowThatIsGoneHandsOverToAllApps() =
        assertEquals(DebloatFilter.ALL, overviewStart(DebloatFilter.CAUTION, cautionShown = false, allRemoved = false))

    @Test fun otherwiseTheCardStartsUnlessEverythingIsRemoved() {
        assertNull(overviewStart(null, cautionShown = true, allRemoved = false))
        assertEquals(DebloatFilter.ALL, overviewStart(null, cautionShown = true, allRemoved = true))
    }
}
