package xyz.frentzel.caret.ssh

import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import java.io.File
import java.security.KeyPairGenerator
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.frentzel.caret.core.net.NetworkMonitor
import xyz.frentzel.caret.ssh.port.CryptoPolicy
import xyz.frentzel.caret.ssh.port.HostKeyCheck
import xyz.frentzel.caret.testing.FakeContext
import xyz.frentzel.caret.testing.NoopSessionAlerts
import xyz.frentzel.caret.testing.testBackend

/**
 * A fake [SshConnection] whose [connect] suspends on [connectGate] instead of touching a real
 * socket - see SshConnection.kt's `open` markers, added for exactly this.
 */
private class FakeSshConnection(
    scope: CoroutineScope,
    context: Context,
    onDisconnected: (Boolean) -> Unit = {},
) : SshConnection(scope, context, testBackend, onDisconnected) {
    val connectGate = CompletableDeferred<Unit>()

    @Volatile
    var connectError: Throwable? = null

    @Volatile
    var disconnectCalls = 0

    /**
     * Set the instant [connect] is actually reached and about to suspend on [connectGate] - unlike
     * SessionSummary.status, which is already CONNECTING the moment `openSession` creates the entry,
     * before the async `attemptConnect()` coroutine has even been scheduled. Tests poll this, not
     * `status`, to know the fake connection attempt is genuinely in flight.
     */
    @Volatile
    var connectStarted = false

    @Volatile
    var agentKeysSeen: List<AgentKey>? = null

    @Volatile
    var policySeen: CryptoPolicy? = null

    override suspend fun connect(
        host: String,
        port: Int,
        username: String,
        authMethod: AuthMethod,
        hostKeyVerifier: HostKeyCheck,
        cols: Int,
        rows: Int,
        cellWidthPx: Int,
        cellHeightPx: Int,
        hops: List<ProxyHop>,
        agentKeys: List<AgentKey>,
        policy: CryptoPolicy,
    ) {
        agentKeysSeen = agentKeys
        policySeen = policy
        connectStarted = true
        connectGate.await()
        connectError?.let { throw it }
    }

    override fun disconnect() {
        disconnectCalls++
    }

    @Volatile
    var probeResult = true

    @Volatile
    var probes = 0

    override suspend fun probe(timeoutMs: Long): Boolean {
        probes++
        return probeResult
    }
}

class SessionManagerTest {

    private val notices = CopyOnWriteArrayList<String>()

    private fun newManager(
        tempDir: File,
        networkMonitor: NetworkMonitor = NetworkMonitor.NONE,
    ): SessionManager {
        val context = FakeContext(tempDir)
        return SessionManager(
            context,
            HostVerificationGate(),
            KeyboardInteractiveGate(),
            NoopSessionAlerts(context, notices),
            testBackend,
            networkMonitor,
        )
    }

    private fun spec() = ConnectionSpec(
        hostname = "example.invalid",
        port = 22,
        username = "user",
        authMethod = AuthMethod.Password("hunter2"),
        hostId = null,
    )

    private fun summaryOf(manager: SessionManager, id: Long): SessionSummary =
        manager.summaries.value.first { it.id == id }

    private fun waitUntil(timeoutMs: Long = 5_000, message: String, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!condition()) {
            check(System.currentTimeMillis() < deadline) { message }
            Thread.sleep(1)
        }
    }

    /** What the Session's own connection reports. */
    private fun handleDisconnected(manager: SessionManager, id: Long, clean: Boolean) =
        manager.onDisconnected(id, summaryOf(manager, id).connection, clean)

    @Test
    fun agentKeys_surviveADropAndEveryFailure() {
        val tempDir = createTempDir()
        val manager = newManager(tempDir)
        val connections = CopyOnWriteArrayList<FakeSshConnection>()
        manager.connectionFactory = { _ ->
            FakeSshConnection(
                CoroutineScope(SupervisorJob() + Dispatchers.Default),
                FakeContext(tempDir),
            ).also { connections += it }
        }
        val pair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair()
        val keys = listOf(AgentKey(pair.private, pair.public, "laptop"))

        fun awaitConnect(index: Int) =
            waitUntil(message = "timed out waiting for connect() #$index") {
                connections.size > index && connections[index].connectStarted
            }

        fun failConnect(index: Int, id: Long) {
            connections[index].connectError = java.io.IOException("boom")
            connections[index].connectGate.complete(Unit)
            waitUntil(message = "timed out waiting for FAILED") { summaryOf(manager, id).status == SessionStatus.FAILED }
        }

        val keptId = manager.openSession(spec(), keys)
        manager.beginConnectIfNeeded(keptId, 80, 24, 8, 16)
        awaitConnect(0)
        assertEquals(1, connections[0].agentKeysSeen?.size)
        connections[0].connectGate.complete(Unit)
        waitUntil(message = "timed out waiting for CONNECTED") { summaryOf(manager, keptId).status == SessionStatus.CONNECTED }
        handleDisconnected(manager, keptId, clean = false)

        manager.reconnectNow(keptId)
        awaitConnect(1)
        assertEquals(1, connections[1].agentKeysSeen?.size)
        connections[1].connectError = java.io.IOException("boom")
        connections[1].connectGate.complete(Unit)
        waitUntil(message = "timed out waiting for the next wait") { summaryOf(manager, keptId).waitingToRetry }
        manager.reconnectNow(keptId)
        awaitConnect(2)
        assertEquals(1, connections[2].agentKeysSeen?.size)
        assertTrue(notices.isEmpty())

        val failedId = manager.openSession(spec(), keys)
        manager.beginConnectIfNeeded(failedId, 80, 24, 8, 16)
        awaitConnect(3)
        failConnect(3, failedId)
        manager.reconnectNow(failedId)
        awaitConnect(4)
        assertEquals(1, connections[4].agentKeysSeen?.size)
        assertTrue(notices.isEmpty())
    }

    /** Waits until every coroutine the manager launched is done: a cancelled one still finishes its step. */
    private fun awaitManagerIdle(manager: SessionManager) =
        waitUntil(message = "manager coroutines never finished") { managerJobs(manager) == 0 }

    private fun managerJobs(manager: SessionManager): Int {
        val scope = SessionManager::class.java.getDeclaredField("managerScope")
            .apply { isAccessible = true }.get(manager) as CoroutineScope
        return scope.coroutineContext[kotlinx.coroutines.Job]!!.children.count()
    }

    /** Runs [first] and [second] at the same moment on two threads, and returns what either threw. */
    private fun together(first: () -> Unit, second: () -> Unit): List<Throwable> {
        val thrown = CopyOnWriteArrayList<Throwable>()
        val barrier = java.util.concurrent.CyclicBarrier(2)
        listOf(first, second).map { body ->
            kotlin.concurrent.thread {
                barrier.await()
                runCatching(body).onFailure { thrown += (it as? java.lang.reflect.InvocationTargetException)?.targetException ?: it }
            }
        }.forEach { it.join() }
        return thrown
    }

    /** The check that the attempt is still the current one and the status it writes have to be one step. */
    @Test
    fun aShellEndingAsTheConnectionSucceeds_neverLeavesItOpen() {
        val tempDir = createTempDir()
        val manager = newManager(tempDir)
        lateinit var fake: FakeSshConnection
        manager.connectionFactory = { _ ->
            FakeSshConnection(CoroutineScope(SupervisorJob() + Dispatchers.Default), FakeContext(tempDir)).also { fake = it }
        }
        repeat(3_000) { round ->
            val id = manager.openSession(spec())
            manager.beginConnectIfNeeded(id, 80, 24, 8, 16)
            waitUntil(message = "never dialled") { fake.connectStarted }
            val started = fake
            together({ started.connectGate.complete(Unit) }, {
                repeat(round % 40) { Thread.onSpinWait() }
                handleDisconnected(manager, id, clean = true)
            })
            awaitManagerIdle(manager)
            assertTrue("round $round: still listed", manager.summaries.value.isEmpty())
            assertTrue("round $round: left open", started.disconnectCalls > 0)
        }
    }

    /** Kotlin copies a collection of one by taking its first element, which is gone if it was just closed. */
    @Test
    fun closingTheOnlySessionWhileItsStatusIsPublished_throwsNothing() {
        val tempDir = createTempDir()
        val context = FakeContext(tempDir)
        val manager = newManager(tempDir)
        manager.connectionFactory = { _ ->
            FakeSshConnection(CoroutineScope(SupervisorJob() + Dispatchers.Default), context)
        }
        repeat(20_000) { round ->
            val id = manager.openSession(spec())
            val thrown = together({ manager.closeSession(id) }, { manager.disconnectAll(); manager.stopForwarding(id) })
            assertEquals("round $round", emptyList<Throwable>(), thrown)
        }
    }

    @Test
    fun aStaleAttemptFailingLate_leavesTheAgentKeysAlone() {
        val tempDir = createTempDir()
        val manager = newManager(tempDir)
        val connections = CopyOnWriteArrayList<FakeSshConnection>()
        manager.connectionFactory = { _ ->
            FakeSshConnection(
                CoroutineScope(SupervisorJob() + Dispatchers.Default),
                FakeContext(tempDir),
            ).also { connections += it }
        }
        val pair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair()
        val id = manager.openSession(spec(), listOf(AgentKey(pair.private, pair.public, "laptop")))
        manager.beginConnectIfNeeded(id, 80, 24, 8, 16)
        waitUntil(message = "timed out waiting for connect() #0") { connections.size > 0 && connections[0].connectStarted }

        // Something newer takes over the entry (here a drop) while attempt #0 is still
        // in flight; then #0 fails. Its failure is stale and must change nothing.
        manager.reconnectInitialDelayMs = 60_000
        handleDisconnected(manager, id, clean = false)
        connections[0].connectError = java.io.IOException("boom")
        connections[0].connectGate.complete(Unit)
        // Its coroutine; the wait to reconnect is the other one.
        waitUntil(message = "attempt #0 never finished") { managerJobs(manager) == 1 }
        assertEquals("Connection lost." to true, summaryOf(manager, id).let { it.error to it.waitingToRetry })

        manager.reconnectNow(id)
        waitUntil(message = "timed out waiting for connect() #1") { connections.size > 1 && connections[1].connectStarted }
        assertEquals(1, connections[1].agentKeysSeen?.size)
    }

    private class Forwarding(val manager: SessionManager, val id: Long, val connection: FakeSshConnection)

    private fun openForwarding(keys: List<AgentKey>, beforeConnected: (SessionManager, Long) -> Unit = { _, _ -> }): Forwarding {
        val tempDir = createTempDir()
        val manager = newManager(tempDir)
        var fake: FakeSshConnection? = null
        manager.connectionFactory = { _ ->
            FakeSshConnection(CoroutineScope(SupervisorJob() + Dispatchers.Default), FakeContext(tempDir)).also { fake = it }
        }
        val id = manager.openSession(spec(), keys)
        manager.beginConnectIfNeeded(id, 80, 24, 8, 16)
        waitUntil(message = "timed out waiting for connect()") { fake?.connectStarted == true }
        beforeConnected(manager, id)
        fake!!.connectGate.complete(Unit)
        waitUntil(message = "timed out waiting for CONNECTED") { summaryOf(manager, id).status == SessionStatus.CONNECTED }
        return Forwarding(manager, id, fake!!)
    }

    private fun oneKey(): List<AgentKey> {
        val pair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair()
        return listOf(AgentKey(pair.private, pair.public, "laptop"))
    }

    @Test
    fun agentMarker_showsOnlyForAConnectedSessionThatIsReallyForwarding() {
        val live = openForwarding(oneKey())
        assertTrue(summaryOf(live.manager, live.id).agentForwarding)

        handleDisconnected(live.manager, live.id, clean = false)
        assertFalse(summaryOf(live.manager, live.id).agentForwarding)
    }

    @Test
    fun stoppedForwarding_staysOffAfterAReconnect() {
        val tempDir = createTempDir()
        val manager = newManager(tempDir)
        val connections = CopyOnWriteArrayList<FakeSshConnection>()
        manager.connectionFactory = { _ ->
            FakeSshConnection(CoroutineScope(SupervisorJob() + Dispatchers.Default), FakeContext(tempDir)).also { connections += it }
        }
        val id = manager.openSession(spec(), oneKey())
        fun connected(index: Int) {
            waitUntil(message = "timed out waiting for connect() #$index") { connections.size > index && connections[index].connectStarted }
            connections[index].connectGate.complete(Unit)
            waitUntil(message = "timed out waiting for CONNECTED") { summaryOf(manager, id).status == SessionStatus.CONNECTED }
        }
        manager.beginConnectIfNeeded(id, 80, 24, 8, 16)
        connected(0)
        manager.stopForwarding(id)
        assertFalse(summaryOf(manager, id).agentForwarding)
        assertEquals(SessionStatus.CONNECTED, summaryOf(manager, id).status)
        assertEquals(0, connections[0].disconnectCalls)
        handleDisconnected(manager, id, clean = false)
        manager.reconnectNow(id)
        connected(1)
        assertEquals(0, connections[1].agentKeysSeen?.size)
    }

    @Test
    fun aRefusedRequest_asksWhetherToStopForwarding_onlyWhileThatCanBeStopped() {
        val tempDir = createTempDir()
        val manager = newManager(tempDir)
        val connections = CopyOnWriteArrayList<FakeSshConnection>()
        manager.connectionFactory = { _ ->
            FakeSshConnection(CoroutineScope(SupervisorJob() + Dispatchers.Default), FakeContext(tempDir)).also { connections += it }
        }
        val id = manager.openSession(spec(), oneKey())
        fun connected(index: Int) {
            waitUntil(message = "timed out waiting for connect() #$index") { connections.size > index && connections[index].connectStarted }
            connections[index].connectGate.complete(Unit)
            waitUntil(message = "timed out waiting for CONNECTED") { summaryOf(manager, id).status == SessionStatus.CONNECTED }
        }
        fun asks() = summaryOf(manager, id).askToStopForwarding
        manager.beginConnectIfNeeded(id, 80, 24, 8, 16)
        connected(0)
        assertFalse(asks())
        manager.onRequestDeclined(id, connections[0])
        assertTrue(asks())
        manager.keepForwarding(id)
        assertFalse(asks())
        assertTrue(summaryOf(manager, id).agentForwarding)

        manager.onRequestDeclined(id, connections[0])
        handleDisconnected(manager, id, clean = false)
        assertFalse("asked about a connection that ended", asks())
        manager.reconnectNow(id)
        connected(1)
        assertFalse("asked again after a reconnect", asks())
        manager.onRequestDeclined(id, connections[0])
        assertFalse("a late refusal on the old connection", asks())

        manager.onRequestDeclined(id, connections[1])
        manager.stopForwarding(id)
        assertFalse(asks())
        assertFalse(summaryOf(manager, id).agentForwarding)
        assertEquals(SessionStatus.CONNECTED, summaryOf(manager, id).status)
    }

    @Test
    fun agentMarker_returnsWhenAReconnectIsNotRefused() {
        val tempDir = createTempDir()
        val manager = newManager(tempDir)
        val connections = CopyOnWriteArrayList<FakeSshConnection>()
        manager.connectionFactory = { _ ->
            FakeSshConnection(CoroutineScope(SupervisorJob() + Dispatchers.Default), FakeContext(tempDir))
                .also { connections += it }
        }
        val id = manager.openSession(spec(), oneKey())

        fun connect(index: Int, refuse: Boolean) {
            waitUntil(message = "timed out waiting for connect() #$index") {
                connections.size > index && connections[index].connectStarted
            }
            if (refuse) manager.onAgentForwardingRefused(id, summaryOf(manager, id).connection)
            connections[index].connectGate.complete(Unit)
            waitUntil(message = "timed out waiting for CONNECTED") { summaryOf(manager, id).status == SessionStatus.CONNECTED }
        }

        manager.beginConnectIfNeeded(id, 80, 24, 8, 16)
        connect(0, refuse = true)
        assertFalse(summaryOf(manager, id).agentForwarding)
        handleDisconnected(manager, id, clean = false)
        manager.reconnectNow(id)
        connect(1, refuse = false)
        assertTrue(summaryOf(manager, id).agentForwarding)
    }

    @Test
    fun agentMarker_isAbsentWhenTheServerRefusedOrThereAreNoKeys() {
        val refused = openForwarding(oneKey()) { manager, id -> manager.onAgentForwardingRefused(id, summaryOf(manager, id).connection) }
        assertFalse(summaryOf(refused.manager, refused.id).agentForwarding)

        val none = openForwarding(emptyList())
        assertFalse(summaryOf(none.manager, none.id).agentForwarding)
    }

    @Test
    fun agentForwardingRefusalIsNoticedOncePerSession() {
        val tempDir = createTempDir()
        val manager = newManager(tempDir)
        manager.connectionFactory = { _ ->
            FakeSshConnection(CoroutineScope(SupervisorJob() + Dispatchers.Default), FakeContext(tempDir))
        }
        val id = manager.openSession(spec())
        repeat(2) { manager.onAgentForwardingRefused(id, summaryOf(manager, id).connection) }
        assertEquals(1, notices.size)
    }

    /**
     * `handleDisconnected` fires while `attemptConnect` is still suspended inside `connect()` - a
     * shell that ends (or a socket that drops) in the window between `connect()` starting its reader
     * coroutine and the CONNECTED promotion, per attemptConnect's own comment. The stale attempt must
     * not win the race and report a session that in fact just went RECONNECTING.
     */
    @Test
    fun generationGuard_staleAttemptDoesNotPromoteAfterConcurrentDisconnect() {
        val tempDir = createTempDir()
        val manager = newManager(tempDir)
        lateinit var fake: FakeSshConnection
        manager.connectionFactory = { id ->
            FakeSshConnection(
                CoroutineScope(SupervisorJob() + Dispatchers.Default),
                FakeContext(tempDir),
            ).also { fake = it }
        }

        val id = manager.openSession(spec())
        manager.beginConnectIfNeeded(id, 80, 24, 8, 16)

        // Wait for attemptConnect() to actually be suspended inside connect().
        waitUntil(message = "timed out waiting for connect() to be reached") { fake.connectStarted }

        // Reach into the running SessionManager the same way SshConnection's real reader coroutine
        // would: fire the disconnect callback for this id while connect() is still suspended.
        handleDisconnected(manager, id, clean = false) // unclean drop -> RECONNECTING

        assertEquals(SessionStatus.RECONNECTING, summaryOf(manager, id).status)

        // Let the stale connect() attempt finish successfully, then check right away: it must not
        // overwrite the RECONNECTING status the fresher generation just set.
        fake.connectGate.complete(Unit)
        Thread.sleep(50) // give the stale attemptConnect() a chance to (wrongly) land its promotion
        assertNotEquals(
            "a stale attempt must never promote straight to CONNECTED",
            SessionStatus.CONNECTED,
            summaryOf(manager, id).status,
        )
    }

    /** `reconnectNow` must not touch a session that's mid-connect, already connected, or already retrying. */
    @Test
    fun reconnectNow_noOpsWhileConnectingReconnectingOrConnected() {
        val tempDir = createTempDir()
        val manager = newManager(tempDir)
        val factoryCalls = AtomicInteger(0)
        lateinit var fake: FakeSshConnection
        manager.connectionFactory = { id ->
            factoryCalls.incrementAndGet()
            FakeSshConnection(
                CoroutineScope(SupervisorJob() + Dispatchers.Default),
                FakeContext(tempDir),
            ).also { fake = it }
        }

        val id = manager.openSession(spec())
        manager.beginConnectIfNeeded(id, 80, 24, 8, 16)
        waitUntil(message = "timed out waiting for connect() to be reached") { fake.connectStarted }

        var callsBefore = factoryCalls.get()
        manager.reconnectNow(id) // status is CONNECTING -> must no-op
        assertEquals(callsBefore, factoryCalls.get())

        fake.connectGate.complete(Unit)
        waitUntil(message = "timed out waiting for CONNECTED") {
            summaryOf(manager, id).status == SessionStatus.CONNECTED
        }

        manager.reconnectNow(id) // status is CONNECTED -> must no-op too
        assertEquals(callsBefore, factoryCalls.get())

        handleDisconnected(manager, id, clean = false) // unclean drop -> RECONNECTING
        assertEquals(SessionStatus.RECONNECTING, summaryOf(manager, id).status)
        callsBefore = factoryCalls.get()
        manager.reconnectNow(id) // waiting to retry -> tries now
        assertEquals(callsBefore + 1, factoryCalls.get())
        manager.reconnectNow(id) // RECONNECTING, and already trying -> must no-op
        assertEquals(callsBefore + 1, factoryCalls.get())
    }

    /** `reconnectNow` on a waiting or FAILED session replaces the connection and retries. */
    @Test
    fun reconnectNow_replacesConnectionWhenWaitingOrFailed() {
        val tempDir = createTempDir()
        val manager = newManager(tempDir)
        val factoryCalls = AtomicInteger(0)
        val connections = CopyOnWriteArrayList<FakeSshConnection>()
        manager.connectionFactory = { id ->
            factoryCalls.incrementAndGet()
            FakeSshConnection(
                CoroutineScope(SupervisorJob() + Dispatchers.Default),
                FakeContext(tempDir),
            ).also { connections += it }
        }

        // Waiting case: a drop while still connecting.
        val waitingId = manager.openSession(spec())
        manager.beginConnectIfNeeded(waitingId, 80, 24, 8, 16)
        waitUntil(message = "timed out waiting for connect() to be reached") {
            connections.size >= 1 && connections[0].connectStarted
        }
        handleDisconnected(manager, waitingId, clean = false)
        assertTrue(summaryOf(manager, waitingId).waitingToRetry)

        var callsBefore = factoryCalls.get()
        manager.reconnectNow(waitingId)
        assertEquals(callsBefore + 1, factoryCalls.get())
        assertEquals(1, connections[0].disconnectCalls)

        // FAILED case: connect() throws outright, no drop callback involved.
        val failedId = manager.openSession(spec())
        manager.beginConnectIfNeeded(failedId, 80, 24, 8, 16)
        waitUntil(message = "timed out waiting for connect() to be reached") {
            connections.size >= 3 && connections[2].connectStarted
        }
        connections[2].connectError = java.io.IOException("boom")
        connections[2].connectGate.complete(Unit)
        waitUntil(message = "timed out waiting for FAILED") {
            summaryOf(manager, failedId).status == SessionStatus.FAILED
        }

        callsBefore = factoryCalls.get()
        manager.reconnectNow(failedId)
        assertEquals(callsBefore + 1, factoryCalls.get())
    }

    @Test
    fun reconnectNow_aDoubleTapStartsOneAttempt() {
        val tempDir = createTempDir()
        val manager = newManager(tempDir)
        val connections = CopyOnWriteArrayList<FakeSshConnection>()
        manager.connectionFactory = {
            FakeSshConnection(CoroutineScope(SupervisorJob() + Dispatchers.Default), FakeContext(tempDir))
                .also { connections += it }
        }
        val id = manager.openSession(spec())
        manager.beginConnectIfNeeded(id, 80, 24, 8, 16)
        waitUntil(message = "connect() never reached") { connections.size == 1 && connections[0].connectStarted }
        connections[0].connectError = java.io.IOException("boom")
        connections[0].connectGate.complete(Unit)
        waitUntil(message = "never FAILED") { summaryOf(manager, id).status == SessionStatus.FAILED }

        manager.reconnectNow(id)
        manager.reconnectNow(id)

        assertEquals(2, connections.size)
        assertEquals(SessionStatus.CONNECTING, summaryOf(manager, id).status)
    }

    /** Android refuses a foreground service to an app that has just left the screen. */
    @Test
    fun openSession_leavesNoTabWhenTheServiceCannotStart() {
        val dir = createTempDir()
        val context = object : ContextWrapper(FakeContext(dir)) {
            override fun startForegroundService(service: Intent): ComponentName? = throw IllegalStateException("not allowed")

            // What ContextCompat calls on the JVM, where SDK_INT is 0.
            override fun startService(service: Intent): ComponentName? = throw IllegalStateException("not allowed")
        }
        val manager = SessionManager(context, HostVerificationGate(), KeyboardInteractiveGate(), NoopSessionAlerts(context), testBackend)
        val fake = FakeSshConnection(CoroutineScope(SupervisorJob() + Dispatchers.Default), context)
        manager.connectionFactory = { fake }
        assertThrows(IllegalStateException::class.java) { manager.openSession(spec()) }
        assertTrue("a dead tab was left", manager.summaries.value.isEmpty())
        assertFalse(fake.connectStarted)
    }

    /**
     * `closeSession` must complete a still-pending keyboard-interactive prompt for that session
     * rather than leaving it (and attemptConnect's `finally`) blocked forever - see closeSession's
     * own doc on this deadlock hazard.
     */
    @Test
    fun closeSession_completesAPendingKeyboardInteractivePrompt() {
        val tempDir = createTempDir()
        val gate = KeyboardInteractiveGate()
        val provider = gate.newPrompter()
        val kiSpec = spec().copy(authMethod = AuthMethod.KeyboardInteractive(provider))

        val context = FakeContext(tempDir)
        val manager = SessionManager(
            context,
            HostVerificationGate(),
            gate,
            NoopSessionAlerts(context),
            testBackend,
        )
        manager.connectionFactory = { id ->
            FakeSshConnection(
                CoroutineScope(SupervisorJob() + Dispatchers.Default),
                FakeContext(tempDir),
            )
        }

        val id = manager.openSession(kiSpec)
        manager.beginConnectIfNeeded(id, 80, 24, 8, 16)
        gate.label(provider, "test")

        var promptAnswered = false
        val promptThread = Thread {
            promptAnswered = runBlocking {
                // respond() blocks on the same deferred closeSession() must complete.
                provider.respond("", "", "password:", false)
                true
            }
        }
        promptThread.start()

        waitUntil(message = "timed out waiting for the keyboard-interactive prompt to register") {
            gate.pending.value.isNotEmpty()
        }
        manager.closeSession(id)
        promptThread.join(5_000)

        assertTrue(
            "closeSession must unblock a coroutine waiting on a pending keyboard-interactive prompt",
            promptAnswered,
        )
        assertFalse(promptThread.isAlive)
    }

    /**
     * A FAILED attempt inside `reconnectWithBackoff` (`attemptConnect()` throwing rather than dying
     * via `onDisconnected`) must flip the entry back to RECONNECTING and keep retrying on a doubled,
     * capped delay - not stop silently, per reconnectWithBackoff's own comment. Real delays, not a
     * virtual clock: no kotlinx-coroutines-test in this project.
     */
    @Test
    fun backoffResume_failedAttemptFlipsBackToReconnectingAndRetries() {
        val tempDir = createTempDir()
        val manager = newManager(tempDir)
        val callCount = AtomicInteger(0)
        val callTimestamps = CopyOnWriteArrayList<Long>()
        manager.connectionFactory = { id ->
            val call = callCount.incrementAndGet()
            callTimestamps += System.nanoTime()
            FakeSshConnection(
                CoroutineScope(SupervisorJob() + Dispatchers.Default),
                FakeContext(tempDir),
            ).apply {
                // Call 1: the initial connect, succeeds. Call 2: the backoff loop's first retry,
                // fails outright. Call 3: its second retry, succeeds.
                if (call == 2) connectError = java.io.IOException("boom")
                connectGate.complete(Unit)
            }
        }

        val id = manager.openSession(spec())
        manager.beginConnectIfNeeded(id, 80, 24, 8, 16)
        waitUntil(message = "timed out waiting for CONNECTED") {
            summaryOf(manager, id).status == SessionStatus.CONNECTED
        }
        assertEquals(1, callCount.get())

        handleDisconnected(manager, id, clean = false) // unclean -> RECONNECTING, starts the backoff loop
        assertEquals(SessionStatus.RECONNECTING, summaryOf(manager, id).status)

        // Backoff loop's first retry (call 2, ~2s in) fails and must flip back to RECONNECTING
        // rather than getting stuck FAILED.
        waitUntil(timeoutMs = 6_000, message = "timed out waiting for retry #1") { callCount.get() >= 2 }

        // Second retry (call 3, doubled delay: ~4s later) succeeds - only possible if the FAILED
        // retry above did flip back to RECONNECTING and the loop kept going; callCount reaching 3
        // is the real pin, not a status read in between that could pass before the flip-back lands.
        waitUntil(timeoutMs = 8_000, message = "timed out waiting for retry #2 to connect") {
            summaryOf(manager, id).status == SessionStatus.CONNECTED
        }
        assertEquals(3, callCount.get())

        // Pin the doubling itself, not just that a retry eventually happened: the gap between retry
        // #1 and retry #2 must be roughly twice the gap between the initial connect and retry #1 (2s
        // vs 4s), with slack for scheduler jitter - not merely "some retry happened eventually".
        val firstGapMs = (callTimestamps[1] - callTimestamps[0]) / 1_000_000
        val secondGapMs = (callTimestamps[2] - callTimestamps[1]) / 1_000_000
        assertTrue(
            "expected the second backoff gap (${secondGapMs}ms) to be roughly double the first (${firstGapMs}ms)",
            secondGapMs >= firstGapMs * 1.5,
        )
    }

    /** A manager whose connections are [FakeSshConnection]s, each connecting as soon as it is asked. */
    private inner class Rig(tempDir: File, networkMonitor: NetworkMonitor = NetworkMonitor.NONE) {
        val connections = CopyOnWriteArrayList<FakeSshConnection>()
        @Volatile var connectOnce = true
        val manager = newManager(tempDir, networkMonitor = networkMonitor).apply {
            connectionFactory = { id ->
                FakeSshConnection(CoroutineScope(SupervisorJob() + Dispatchers.Default), FakeContext(tempDir))
                    .also { if (connectOnce) it.connectGate.complete(Unit); connections += it }
            }
        }
    }

    @Test
    fun networkChange_probesConnectedSessions_andADeadOneReconnects() {
        val tempDir = createTempDir()
        var onChange: () -> Unit = {}
        val rig = Rig(tempDir, NetworkMonitor { callback -> onChange = callback; AutoCloseable {} })
        val id = rig.manager.openSession(spec())
        rig.manager.beginConnectIfNeeded(id, 80, 24, 8, 16)
        waitUntil(message = "never connected") { summaryOf(rig.manager, id).status == SessionStatus.CONNECTED }
        val first = rig.connections.single()
        first.probeResult = false
        rig.connectOnce = false // the reconnect stays in flight, so RECONNECTING can be seen

        onChange() // the monitor's callback, as the Android one calls it

        waitUntil(message = "a dead connection was not dropped") { summaryOf(rig.manager, id).status == SessionStatus.RECONNECTING }
        assertEquals(1, first.probes)
        assertTrue("the dead connection was not closed", first.disconnectCalls >= 1)
    }

    @Test
    fun networkChange_leavesAHealthySessionAlone() {
        val rig = Rig(createTempDir())
        val id = rig.manager.openSession(spec())
        rig.manager.beginConnectIfNeeded(id, 80, 24, 8, 16)
        waitUntil(message = "never connected") { summaryOf(rig.manager, id).status == SessionStatus.CONNECTED }
        rig.manager.onNetworkChanged()
        waitUntil(message = "never probed") { rig.connections.single().probes == 1 }
        Thread.sleep(100)
        assertEquals(SessionStatus.CONNECTED, summaryOf(rig.manager, id).status)
        assertEquals(1, rig.connections.size)
        assertEquals(0, rig.connections.single().disconnectCalls)
    }

    @Test
    fun networkChange_cutsAReconnectBackoffShort() {
        val rig = Rig(createTempDir())
        rig.manager.reconnectInitialDelayMs = 60_000
        val id = rig.manager.openSession(spec())
        rig.manager.beginConnectIfNeeded(id, 80, 24, 8, 16)
        waitUntil(message = "never connected") { summaryOf(rig.manager, id).status == SessionStatus.CONNECTED }
        handleDisconnected(rig.manager, id, clean = false)
        assertEquals(SessionStatus.RECONNECTING, summaryOf(rig.manager, id).status)
        Thread.sleep(100)
        assertEquals("retried before the backoff", 1, rig.connections.size)

        rig.manager.onNetworkChanged()

        waitUntil(timeoutMs = 2_000, message = "the backoff was not cut short") {
            summaryOf(rig.manager, id).status == SessionStatus.CONNECTED && rig.connections.size == 2
        }
    }

    /** A Key that asks can't reconnect in the background, so opening Caret must not leave up to 30 s to wait. */
    @Test
    fun openingCaret_retriesWaitingSessionsOnly() {
        val rig = Rig(createTempDir())
        rig.manager.reconnectInitialDelayMs = 60_000
        val ids = List(2) { rig.manager.openSession(spec()) }
        ids.forEach { rig.manager.beginConnectIfNeeded(it, 80, 24, 8, 16) }
        waitUntil(message = "never connected") { ids.all { summaryOf(rig.manager, it).status == SessionStatus.CONNECTED } }
        handleDisconnected(rig.manager, ids[0], clean = false)
        assertEquals(SessionStatus.RECONNECTING, summaryOf(rig.manager, ids[0]).status)
        Thread.sleep(100)

        rig.manager.retryWaiting()

        waitUntil(timeoutMs = 2_000, message = "still waiting") { summaryOf(rig.manager, ids[0]).status == SessionStatus.CONNECTED }
        assertEquals(3, rig.connections.size)
        assertEquals("a live Session was probed", 0, rig.connections.sumOf { it.probes })
    }

    /**
     * A drop used to show FAILED (its card, a buzz) for a moment after every retry that didn't get
     * through, and CONNECTING during it.
     */
    @Test
    fun failedRetries_stayReconnecting() {
        val rig = Rig(createTempDir())
        rig.manager.reconnectInitialDelayMs = 20
        val id = rig.manager.openSession(spec())
        rig.manager.beginConnectIfNeeded(id, 80, 24, 8, 16)
        waitUntil(message = "never connected") { summaryOf(rig.manager, id).status == SessionStatus.CONNECTED }
        val seen = CopyOnWriteArrayList<SessionStatus>()
        val watcher = CoroutineScope(Dispatchers.Unconfined).launch {
            rig.manager.summaries.collect { all -> all.firstOrNull { it.id == id }?.let { seen += it.status } }
        }
        rig.manager.connectionFactory = { _ ->
            FakeSshConnection(CoroutineScope(SupervisorJob() + Dispatchers.Default), FakeContext(createTempDir())).also {
                if (rig.connections.size < 4) it.connectError = java.io.IOException("no route")
                it.connectGate.complete(Unit)
                rig.connections += it
            }
        }
        handleDisconnected(rig.manager, id, clean = false)
        waitUntil(message = "never reconnected") { rig.connections.size == 5 && summaryOf(rig.manager, id).status == SessionStatus.CONNECTED }
        watcher.cancel()
        assertEquals(
            listOf(SessionStatus.CONNECTED, SessionStatus.RECONNECTING, SessionStatus.CONNECTED),
            seen.filterIndexed { i, status -> i == 0 || status != seen[i - 1] },
        )
    }

    @Test
    fun aReconnect_waitsForANetwork() {
        var online = false
        var changed: () -> Unit = {}
        val monitor = object : NetworkMonitor {
            override fun start(onChange: () -> Unit): AutoCloseable {
                changed = onChange
                return AutoCloseable {}
            }
            override fun isOnline() = online
        }
        val rig = Rig(createTempDir(), monitor)
        rig.manager.reconnectInitialDelayMs = 10
        val id = rig.manager.openSession(spec())
        rig.manager.beginConnectIfNeeded(id, 80, 24, 8, 16)
        waitUntil(message = "never connected") { summaryOf(rig.manager, id).status == SessionStatus.CONNECTED }
        handleDisconnected(rig.manager, id, clean = false)
        Thread.sleep(300)
        assertEquals("dialled with no network", 1, rig.connections.size)
        assertEquals(SessionStatus.RECONNECTING, summaryOf(rig.manager, id).status)

        online = true
        changed()
        waitUntil(message = "the network's return didn't reconnect") { summaryOf(rig.manager, id).status == SessionStatus.CONNECTED }
        assertEquals(2, rig.connections.size)
    }

    @Test
    fun whileReconnecting_theReasonIsShown_andARetryNowThatFailsGoesOnWaiting() {
        val rig = Rig(createTempDir())
        rig.manager.reconnectInitialDelayMs = 60_000
        val id = rig.manager.openSession(spec())
        rig.manager.beginConnectIfNeeded(id, 80, 24, 8, 16)
        waitUntil(message = "never connected") { summaryOf(rig.manager, id).status == SessionStatus.CONNECTED }
        handleDisconnected(rig.manager, id, clean = false)
        assertEquals("Connection lost." to true, summaryOf(rig.manager, id).let { it.error to it.waitingToRetry })

        rig.connectOnce = false
        rig.manager.reconnectNow(id, spec().copy(hostname = "moved.invalid"))
        assertEquals("Connection lost." to false, summaryOf(rig.manager, id).let { it.error to it.waitingToRetry })
        waitUntil(message = "never dialled") { rig.connections[1].connectStarted }
        rig.connections[1].connectError = java.net.ConnectException("refused")
        rig.connections[1].connectGate.complete(Unit)
        waitUntil(message = "not waiting again") { summaryOf(rig.manager, id).waitingToRetry }
        val after = summaryOf(rig.manager, id)
        assertEquals(SessionStatus.RECONNECTING, after.status)
        assertTrue(after.error, after.error!!.startsWith("Could not reach the Server"))
        assertEquals("user@moved.invalid:22", after.label)
    }

    /** The wait can run out while the user unlocks the login: what they saved was then ignored, by every later try too. */
    @Test
    fun aRetryWithNewSettings_replacesATryAlreadyRunning() {
        val rig = Rig(createTempDir())
        rig.manager.reconnectInitialDelayMs = 60_000
        val id = rig.manager.openSession(spec())
        rig.manager.beginConnectIfNeeded(id, 80, 24, 8, 16)
        waitUntil(message = "never connected") { summaryOf(rig.manager, id).status == SessionStatus.CONNECTED }
        handleDisconnected(rig.manager, id, clean = false)
        rig.connectOnce = false
        rig.manager.retryWaiting()
        val old = rig.connections[1]
        waitUntil(message = "never dialled") { old.connectStarted }

        rig.manager.reconnectNow(id, spec().copy(hostname = "moved.invalid"))

        assertEquals("the new settings were ignored", 3, rig.connections.size)
        assertEquals("user@moved.invalid:22", summaryOf(rig.manager, id).label)
        assertTrue("the try with the old ones goes on", old.disconnectCalls > 0)
        // The old try ends late, and says nothing any more.
        old.connectGate.complete(Unit)
        rig.connections[2].connectGate.complete(Unit)
        waitUntil(message = "never connected again") { summaryOf(rig.manager, id).status == SessionStatus.CONNECTED }
        assertTrue(summaryOf(rig.manager, id).connection === rig.connections[2])

        // One that is connected stays as it is.
        rig.manager.reconnectNow(id, spec())
        assertEquals(3, rig.connections.size)
    }

    /** A drop used to be told by the Session alone, so one reported late ended the connection that replaced it. */
    @Test
    fun whatAnOldConnectionReportsLate_leavesTheNewOneAlone() {
        val rig = Rig(createTempDir())
        rig.manager.reconnectInitialDelayMs = 60_000
        val id = rig.manager.openSession(spec(), oneKey())
        rig.manager.beginConnectIfNeeded(id, 80, 24, 8, 16)
        waitUntil(message = "never connected") { summaryOf(rig.manager, id).status == SessionStatus.CONNECTED }
        handleDisconnected(rig.manager, id, clean = false)
        rig.manager.retryWaiting()
        waitUntil(message = "never reconnected") { summaryOf(rig.manager, id).status == SessionStatus.CONNECTED }

        rig.manager.onDisconnected(id, rig.connections[0], clean = false)
        rig.manager.onDisconnected(id, rig.connections[0], clean = true)
        rig.manager.onAgentForwardingRefused(id, rig.connections[0])

        assertEquals(SessionStatus.CONNECTED, summaryOf(rig.manager, id).status)
        assertTrue(summaryOf(rig.manager, id).agentForwarding)
        assertEquals(2, rig.connections.size)
    }

    /** The wait running out just as it is cut short is one new connection, not two. */
    @Test
    fun aWaitEndingAsItIsCutShort_dialsOnce() {
        lateinit var rig: Rig
        val asked = AtomicInteger()
        // Asked by the timer, once its wait is over and just before it dials.
        rig = Rig(createTempDir(), object : NetworkMonitor {
            override fun start(onChange: () -> Unit) = AutoCloseable {}
            override fun isOnline(): Boolean {
                if (asked.getAndIncrement() == 0) rig.manager.retryWaiting()
                return true
            }
        })
        rig.manager.reconnectInitialDelayMs = 10
        val id = rig.manager.openSession(spec())
        rig.manager.beginConnectIfNeeded(id, 80, 24, 8, 16)
        waitUntil(message = "never connected") { summaryOf(rig.manager, id).status == SessionStatus.CONNECTED }
        handleDisconnected(rig.manager, id, clean = false)
        awaitManagerIdle(rig.manager)
        assertEquals(1, asked.get())
        assertEquals(SessionStatus.CONNECTED, summaryOf(rig.manager, id).status)
        assertEquals(2, rig.connections.size)
    }

    @Test
    fun aConnectionMadeAfterItsSessionClosed_isEnded() {
        val rig = Rig(createTempDir())
        rig.connectOnce = false
        val id = rig.manager.openSession(spec())
        rig.manager.beginConnectIfNeeded(id, 80, 24, 8, 16)
        val connection = rig.connections.single()
        waitUntil(message = "never dialled") { connection.connectStarted }
        rig.manager.closeSession(id)
        val before = connection.disconnectCalls
        connection.connectGate.complete(Unit)
        waitUntil(message = "left open") { connection.disconnectCalls > before }
        assertTrue(rig.manager.summaries.value.isEmpty())
    }

    /** Everything that can happen to a Session, at once: whatever the order, one connection at most is left, and it is the one shown. */
    @Test
    fun anyOrderOfEvents_leavesNoConnectionBehind() {
        repeat(150) { round ->
            val random = java.util.Random(round.toLong())
            val rig = Rig(createTempDir())
            rig.manager.reconnectInitialDelayMs = 1
            val id = rig.manager.openSession(spec(), oneKey())
            rig.manager.beginConnectIfNeeded(id, 80, 24, 8, 16)
            val closes = round % 3 == 0
            val threads = List(4) { n ->
                val moves = List(25) { random.nextInt(6) }
                kotlin.concurrent.thread {
                    moves.forEachIndexed { i, move ->
                        val connection = rig.connections.last()
                        when (move) {
                            0 -> rig.manager.onDisconnected(id, connection, clean = false)
                            1 -> if (closes) rig.manager.onDisconnected(id, connection, clean = true)
                            2 -> rig.manager.reconnectNow(id)
                            3 -> rig.manager.retryWaiting()
                            4 -> { connection.probeResult = false; rig.manager.onNetworkChanged() }
                            5 -> rig.manager.updateSize(id, 80 + i, 24, 8, 16)
                        }
                        if (closes && n == 0 && i == 15) rig.manager.closeSession(id)
                    }
                }
            }
            threads.forEach { it.join() }
            awaitManagerIdle(rig.manager)
            val last = rig.manager.summaries.value.singleOrNull()
            assertEquals("round $round", closes, last == null)
            if (last != null) assertTrue("round $round: ${last.status}", last.status == SessionStatus.CONNECTED)
            rig.connections.filter { it !== last?.connection }.forEach { assertTrue("round $round: one was left open", it.disconnectCalls > 0) }
        }
    }

    @Test
    fun networkChange_leavesAFailedSessionForTheUser() {
        val rig = Rig(createTempDir())
        rig.manager.connectionFactory = { _ ->
            FakeSshConnection(CoroutineScope(SupervisorJob() + Dispatchers.Default), FakeContext(createTempDir())).also {
                it.connectError = java.net.ConnectException("refused")
                it.connectGate.complete(Unit)
                rig.connections += it
            }
        }
        val id = rig.manager.openSession(spec())
        rig.manager.beginConnectIfNeeded(id, 80, 24, 8, 16)
        waitUntil(message = "never failed") { summaryOf(rig.manager, id).status == SessionStatus.FAILED }
        rig.manager.onNetworkChanged()
        Thread.sleep(100)
        assertEquals(SessionStatus.FAILED, summaryOf(rig.manager, id).status)
        assertEquals(1, rig.connections.size)
        assertEquals(0, rig.connections.single().probes)
    }
}

private fun createTempDir(): File =
    kotlin.io.path.createTempDirectory("session-manager-test").toFile().apply { deleteOnExit() }
