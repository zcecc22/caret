package xyz.frentzel.caret.ssh

import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.frentzel.caret.ssh.port.SshAuthFailed
import xyz.frentzel.caret.ssh.port.SshNegotiationFailed

/** [describeConnectFailure] is as much about what it leaves alone as what it rewrites. */
class ConnectFailureTest {
    private val password = AuthMethod.Password("hunter2")
    private val key = AuthMethod.PrivateKey("-----BEGIN OPENSSH PRIVATE KEY-----", null)

    @Test
    fun exhaustedMethods_isRewritten() {
        val message = describeConnectFailure(
            SshAuthFailed("Exhausted available authentication methods", null, rejected = true),
            password
        )

        assertEquals(
            "Authentication failed: the server rejected that Username or Password.",
            message
        )
        assertFalse(
            "sshj's wording must not survive into user-visible text",
            message.contains("Exhausted")
        )
    }

    @Test
    fun signatureRefusal_beatsExhaustedMethods() {
        val exhausted = SshAuthFailed(
            "Exhausted available authentication methods",
            java.io.IOException("no", SignatureRefused(SignRefusal.DECLINED)),
            rejected = true,
        )

        assertEquals("You refused the Signature.", describeConnectFailure(exhausted, key))
    }

    @Test
    fun aLockedFingerprintSensor_isNotCalledARefusal() {
        val locked = SshAuthFailed("no", SignatureRefused(SignRefusal.UNAVAILABLE), rejected = true)
        assertTrue(describeConnectFailure(locked, key).startsWith("Android couldn't check your fingerprint."))
        assertTrue("each retry would only fail again", locked.makesRetryPointless())
    }

    @Test
    fun exhaustedMethods_namesTheCredentialUsed() {
        val exhausted = SshAuthFailed("Exhausted available authentication methods", null, rejected = true)

        assertTrue(describeConnectFailure(exhausted, key).contains("Username or Key"))
        assertTrue(describeConnectFailure(exhausted, password).contains("Username or Password"))
    }

    /** A wrong username and a wrong password look identical from here; the server will not say which. */
    @Test
    fun exhaustedMethods_doesNotBlameThePasswordAlone() {
        val message = describeConnectFailure(
            SshAuthFailed("Exhausted available authentication methods", null, rejected = true),
            password
        )

        assertTrue(message.contains("Username or Password"))
    }

    @Test
    fun otherAuthFailures_passThroughVerbatim() {
        val specific = SshAuthFailed("Could not decrypt the private key - wrong passphrase?", null, rejected = false)

        assertEquals(
            "Could not decrypt the private key - wrong passphrase?",
            describeConnectFailure(specific, key)
        )
    }

    /** An sshj upgrade that rewords the message degrades to today's behaviour rather than to a wrong claim. */
    @Test
    fun aFailureTheServerDidNotReject_isNotRewritten() {
        val rephrased = SshAuthFailed("No more authentication methods available", null, rejected = false)

        assertEquals(
            "No more authentication methods available",
            describeConnectFailure(rephrased, password)
        )
    }

    @Test
    fun transportFailures_gainASubject() {
        assertTrue(
            describeConnectFailure(
                ConnectException("Connection refused"),
                password
            ).contains("Host and port")
        )
        assertTrue(
            describeConnectFailure(
                UnknownHostException("nope.invalid"),
                password
            ).contains("did not resolve")
        )
        assertTrue(
            describeConnectFailure(
                SocketTimeoutException("Read timed out"),
                password
            ).contains("did not respond in time")
        )
    }

    @Test
    fun noCommonAlgorithm_namesTheSettingThatFixesIt_andRetryingIsPointless() {
        val e = java.io.IOException("connect failed", SshNegotiationFailed("Unable to reach a settlement of [a] and [b]", null))
        assertEquals(
            "The server offers no algorithms Caret accepts. If you trust this server, turn on Allow Legacy Algorithms in its settings.",
            describeConnectFailure(e, password),
        )
        assertTrue(e.makesRetryPointless())
    }

    @Test
    fun anExceptionWithNoMessage_doesNotRenderNull() {
        assertEquals("Connection failed", describeConnectFailure(RuntimeException(), password))
    }

    @Test
    fun aKeyTheKeystoreGaveUpOn_saysWhatToDo_andRetryingIsPointless() {
        val e = java.io.IOException("auth failed", HardwareKeyLost())
        assertEquals(
            "This Key can't be used any more: the phone's fingerprints changed. Delete it and generate a new one.",
            describeConnectFailure(e, password),
        )
        assertTrue(e.makesRetryPointless())
    }
}
