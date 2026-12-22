package com.swedishfrenchpress.felt

import org.junit.Assert.fail
import org.junit.Test

/** Fails on purpose, to prove a failing test stops a merge. Never merge this. */
class DeliberateFailureTest {
    @Test
    fun thisFailsOnPurpose() = fail("Failing on purpose")
}
