package com.autoexpensetracker.util

import com.autoexpensetracker.Checks
import org.junit.Test

class FabScrollTest {
    private val checks = Checks()

    @Test
    fun allChecks() {
        checks.check("down hides", !FabScroll.visibleAfter(true, -20f, 0f))
        checks.check("up shows", FabScroll.visibleAfter(false, 20f, 0f))
        checks.check("pull at top shows", FabScroll.visibleAfter(false, 0f, 20f))
        checks.check("short list stays", FabScroll.visibleAfter(true, 0f, -20f))
        checks.check("jitter keeps hidden", !FabScroll.visibleAfter(false, 0.5f, 0f))
        checks.check("jitter keeps shown", FabScroll.visibleAfter(true, -0.5f, 0f))
        checks.assertAll()
    }
}
