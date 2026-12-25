package io.github.m51hero.covenant

import java.util.Base64
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class BridgeInvitationTest {
    private val id = ByteArray(16) { (it + 1).toByte() }
    private val secret = ByteArray(32) { (it + 2).toByte() }
    private val token = ByteArray(16) { (it + 3).toByte() }
    private val cert = ByteArray(32) { (it + 4).toByte() }
    private val endpoint = "https://192.168.1.4:55382/v1/bridge"
    private val raw = """{"certificateSha256":"${encode(cert)}","endpoint":"$endpoint","pairId":"${encode(id)}","pairSecret":"${encode(secret)}","token":"${encode(token)}","version":1}"""

    @Test fun acceptsTheWindowsInvitationAndOnlySendsIdAndToken() {
        val result = BridgeInvitation.parse(raw)
        assertEquals(endpoint, result.credentials.endpoint)
        assertArrayEquals(cert, result.credentials.certificateSha256)
        assertArrayEquals(id, result.credentials.pairId)
        assertArrayEquals(secret, result.credentials.pairSecret)
        assertEquals("""{"pairId":"${encode(id)}","token":"${encode(token)}"}""", result.confirmationBody().decodeToString())
    }

    @Test fun rejectsDuplicateFieldsWrongVersionsAndUntrustedAddresses() {
        for (invalid in listOf(
            raw.replace("version", "pairId"), raw.replace("1}", "2}"),
            raw.replace("192.168.1.4", "127.0.0.1"), raw.replace("192.168.1.4", "example.org"),
            raw.replace(encode(token), "A".repeat(22) + "="), raw.replace(encode(secret), "AAA"),
        )) assertThrows(IllegalArgumentException::class.java) { BridgeInvitation.parse(invalid) }
    }

    private fun encode(value: ByteArray) = Base64.getUrlEncoder().withoutPadding().encodeToString(value)
}
