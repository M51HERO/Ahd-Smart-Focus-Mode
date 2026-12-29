package io.github.m51hero.covenant

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ManualFrameRequestsTest {
    @Test fun discardsBufferedFrameAndClaimsAtMostOne() {
        val requests = ManualFrameRequests()
        assertNull(requests.claimNextFrame())
        val token = requests.start()
        assertNull(requests.claimNextFrame())
        assertFalse(requests.isCurrent(token))
        assertSame(token, requests.claimNextFrame())
        assertTrue(requests.isCurrent(token))
        assertNull(requests.claimNextFrame())
    }

    @Test fun cancellationDuringFrameCopyInvalidatesTheClaim() {
        val requests = ManualFrameRequests()
        val token = requests.start()
        requests.claimNextFrame()
        assertSame(token, requests.claimNextFrame())
        requests.cancel()
        assertFalse(requests.isCurrent(token))
        assertNull(requests.claimNextFrame())
    }

    @Test fun replacementCannotReuseAnExpiredClaimOrInheritItsBufferedFrame() {
        val requests = ManualFrameRequests()
        val expired = requests.start()
        requests.claimNextFrame()
        assertSame(expired, requests.claimNextFrame())
        requests.cancel()
        val replacement = requests.start()
        assertFalse(requests.isCurrent(expired))
        assertNull(requests.claimNextFrame())
        assertSame(replacement, requests.claimNextFrame())
        assertFalse(requests.isCurrent(expired))
        assertTrue(requests.isCurrent(replacement))
    }
}
