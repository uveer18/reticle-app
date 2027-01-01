package com.reticle.app.service

import com.reticle.app.model.CaptureMode
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@org.robolectric.annotation.Config(sdk = [34], application = android.app.Application::class)
@RunWith(RobolectricTestRunner::class)
class SessionHistoryTest {
    @Test fun reloadKeepsLatestOutcomeAndOrder() {
        val app = RuntimeEnvironment.getApplication()
        val store = SessionHistory(app)
        val first = HistoryEntry("a", 1000, 5250, CaptureMode.INTERVAL, 2.5, 3, 3, 2, 0, 1, false, true)
        val last = first.copy(id = "b", mode = CaptureMode.IMMEDIATE, interval = null, simulated = true)
        store.record(first)
        store.record(last.copy(completed = false))
        store.record(last)
        assertEquals(listOf(last, first), SessionHistory(app).entries.value)
    }
}
