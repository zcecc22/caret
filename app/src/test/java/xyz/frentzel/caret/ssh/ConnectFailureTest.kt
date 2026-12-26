package xyz.frentzel.caret.ssh

import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.frentzel.caret.ssh.port.CryptoPolicy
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
        val e = java.io.IOException("connect failed", SshNegotiationFailed("Unable to reach a settlement of [a] and [b]", null, legacyHelps = true))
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

    /** The switch used to be named whatever the server offered, and also when it was already on. */
    @Test
    fun noCommonAlgorithm_doesNotNameASettingThatWouldNotHelp() {
        val e = SshNegotiationFailed("none", null, legacyHelps = false)
        assertEquals("The server offers no algorithms Caret supports, not even with Allow Legacy Algorithms.", describeConnectFailure(e, password))
        assertTrue(e.makesRetryPointless())
    }

    @Test
    fun legacyHelps_onlyIfItAddsSomethingTheServerOffered() {
        assertTrue(CryptoPolicy.legacyHelps(CryptoPolicy.MODERN, listOf("diffie-hellman-group1-sha1", "diffie-hellman-group14-sha1")))
        assertFalse(CryptoPolicy.legacyHelps(CryptoPolicy.MODERN, listOf("diffie-hellman-group1-sha1")))
        assertFalse(CryptoPolicy.legacyHelps(CryptoPolicy.LEGACY, listOf("diffie-hellman-group14-sha1")))
        assertFalse(CryptoPolicy.legacyHelps(CryptoPolicy.MODERN, emptyList()))
    }

    private fun trace(first: StepState, second: StepState = StepState.NOT_REACHED) = ConnectTrace(
        listOf(first, second).map { HopTrace("h", "h:22", isTarget = false, steps = mapOf(ConnectStep.REACH to it)) },
    )

    @Test
    fun onlySilenceFromTheFirstMachine_canBeTheLocalNetworkPermission() {
        val silent = SocketTimeoutException("connect timed out")
        val noRoute = ConnectException("failed to connect to /192.168.1.2 (port 22): connect failed: EHOSTUNREACH (No route to host)")
        val refused = ConnectException("failed to connect to /192.168.1.2 (port 22): connect failed: ECONNREFUSED (Connection refused)")
        assertTrue(mayBeLocalNetworkBlock(silent, trace(StepState.FAILED)))
        assertTrue(mayBeLocalNetworkBlock(noRoute, trace(StepState.FAILED)))
        assertFalse("a refusal is an answer", mayBeLocalNetworkBlock(refused, trace(StepState.FAILED)))
        assertFalse("behind a Jump Host", mayBeLocalNetworkBlock(silent, trace(StepState.DONE, StepState.FAILED)))
        assertFalse(mayBeLocalNetworkBlock(UnknownHostException("nas"), trace(StepState.FAILED)))
        assertFalse(mayBeLocalNetworkBlock(silent, null))
    }

    /** It goes in a notification, which the lock screen shows. */
    @Test
    fun theReasonReconnectingStopped_neverQuotesTheServer() {
        val hostile = SshAuthFailed("hunter2 is wrong, call 555-0100", null, rejected = false)
        assertEquals("Signing in failed.", hostile.stopReason())
        assertEquals("You refused the Signature.", SshAuthFailed("x", SignatureRefused(SignRefusal.DECLINED), rejected = true).stopReason())
    }
}
