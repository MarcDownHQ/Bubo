package dev.marcdown.bubo.tv

import dev.marcdown.bubo.core.Pairing
import java.util.Base64

internal class MediaBinding(private val sender: String) {
    val token: String = Base64.getEncoder().encodeToString(Pairing.nonce())
    private var claimed = false

    @Synchronized
    fun claim(peer: String, requested: String): Boolean {
        if (claimed || peer != sender || requested != token) return false
        claimed = true
        return true
    }
}
