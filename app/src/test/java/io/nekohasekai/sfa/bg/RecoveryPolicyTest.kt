package io.nekohasekai.sfa.bg

import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class RecoveryPolicyTest {
    @Test fun manualStopWinsEvenWithNoSelection() {
        assertFalse(RecoveryPolicy.canStart(false, -1, true) { error("must not prompt") })
    }

    @Test fun missingSelectionAndRevokedPermissionCannotStart() {
        assertThrows(RecoveryPolicy.Blocked::class.java) {
            RecoveryPolicy.canStart(true, -1, false) { true }
        }
        assertThrows(RecoveryPolicy.Blocked::class.java) {
            RecoveryPolicy.canStart(true, 1, true) { false }
        }
    }

    @Test fun proxyDoesNotQueryVpnAndAuthorizedVpnRestores() {
        assertTrue(RecoveryPolicy.canStart(true, 1, false) { error("must not prompt") })
        assertTrue(RecoveryPolicy.canStart(true, 1, true) { true })
    }
}
