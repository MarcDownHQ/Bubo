package dev.marcdown.bubo.tv

import org.junit.Assert.*
import org.junit.Test

class MediaBindingTest {
    @Test fun onlyTheSamePeerCanClaimTheStreamOnce() {
        val binding = MediaBinding("sender")
        assertFalse(binding.claim("other", binding.token))
        assertFalse(binding.claim("sender", ""))
        assertTrue(binding.claim("sender", binding.token))
        assertFalse(binding.claim("sender", binding.token))
    }

    @Test fun reconnectInvalidatesThePreviousToken() {
        val previous = MediaBinding("sender")
        val current = MediaBinding("sender")
        assertFalse(current.claim("sender", previous.token))
        assertTrue(current.claim("sender", current.token))
    }
}
