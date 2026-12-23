package xyz.frentzel.caret.ssh

import xyz.frentzel.caret.ssh.port.HostKeyCheck
import xyz.frentzel.caret.ssh.port.SshHostKeyRejected
import xyz.frentzel.caret.ssh.wire.SshPublicKey
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/** The steps of opening a session, in order. A jump host has every step but [SHELL]. */
enum class ConnectStep { REACH, SECURE_CHANNEL, HOST_KEY, SIGN_IN, SHELL }

enum class StepState { DONE, FAILED, NOT_REACHED }

/** One machine on the way: a jump host, or the target ([isTarget]). */
data class HopTrace(
    val label: String,
    val hostPort: String,
    val isTarget: Boolean,
    val steps: Map<ConnectStep, StepState>,
) {
    val failed: Boolean get() = StepState.FAILED in steps.values
}

/**
 * How far the last connection attempt got, hop by hop, for the failed-session card: which step
 * failed, so "Couldn't connect" says where. Recorded by Caret around its own calls into the port, not
 * by the library, so it adds nothing to the connection path and reads the same on every backend.
 */
data class ConnectTrace(val hops: List<HopTrace>) {
    val target: HopTrace? get() = hops.lastOrNull { it.isTarget }
}

/** Records a [ConnectTrace] while a connection is made. One per attempt; thread-safe. */
internal class ConnectTracer {
    private class Hop(val label: String, val hostPort: String, val isTarget: Boolean, val direct: Boolean) {
        val steps = LinkedHashMap<ConnectStep, StepState>().apply {
            for (step in ConnectStep.entries) {
                if (step != ConnectStep.SHELL || isTarget) put(step, StepState.NOT_REACHED)
            }
        }
    }

    private val hops = mutableListOf<Hop>()
    private var current = -1

    /**
     * Every machine on the way, in order, before any is dialled, so a trace that stops at a jump
     * host still lists the target as not reached. [Machine.direct]: dialled over TCP by the library
     * itself, which does TCP and key exchange in one call, so REACH is only known done once the host
     * key is asked about. A hop through a tunnel has REACH marked when the tunnel opens.
     */
    @Synchronized
    fun plan(machines: List<Machine>) {
        hops.clear()
        machines.mapTo(hops) { Hop(it.label, "${it.host}:${it.port}", it.isTarget, it.direct) }
        current = -1
    }

    /** The next planned machine is being dialled. */
    @Synchronized
    fun next() {
        if (current < hops.lastIndex) current++
    }

    data class Machine(val label: String, val host: String, val port: Int, val isTarget: Boolean, val direct: Boolean)

    @Synchronized
    fun done(step: ConnectStep) {
        hops.getOrNull(current)?.steps?.computeIfPresent(step) { _, _ -> StepState.DONE }
    }

    /**
     * The attempt failed with [e]: the current hop's first unfinished step failed. Before a direct
     * hop's host key is asked about, TCP-level errors mean REACH failed and anything else means TCP
     * got through and the key exchange failed.
     */
    @Synchronized
    fun fail(e: Throwable) {
        val hop = hops.getOrNull(current) ?: return
        if (StepState.FAILED in hop.steps.values) return
        val first = hop.steps.entries.firstOrNull { it.value != StepState.DONE }?.key ?: return
        if (e.causes().any { it is SshHostKeyRejected }) {
            hop.steps[ConnectStep.REACH] = StepState.DONE
            hop.steps[ConnectStep.SECURE_CHANNEL] = StepState.DONE
            hop.steps[ConnectStep.HOST_KEY] = StepState.FAILED
            return
        }
        if (first == ConnectStep.REACH && hop.direct && !e.isReachFailure()) {
            hop.steps[ConnectStep.REACH] = StepState.DONE
            hop.steps[ConnectStep.SECURE_CHANNEL] = StepState.FAILED
            return
        }
        hop.steps[first] = StepState.FAILED
    }

    @Synchronized
    fun snapshot(): ConnectTrace =
        ConnectTrace(hops.map { HopTrace(it.label, it.hostPort, it.isTarget, LinkedHashMap(it.steps)) })

    /** [check], noting that the host key was reached and whether it was trusted. */
    fun watching(check: HostKeyCheck): HostKeyCheck = object : HostKeyCheck {
        override fun verify(hostname: String, port: Int, key: SshPublicKey): Boolean {
            done(ConnectStep.REACH)
            done(ConnectStep.SECURE_CHANNEL)
            return check.verify(hostname, port, key).also { if (it) done(ConnectStep.HOST_KEY) }
        }

        override fun knownKeyTypes(hostname: String, port: Int): List<String> = check.knownKeyTypes(hostname, port)
    }
}

private fun Throwable.causes(): Sequence<Throwable> = generateSequence(this) { it.cause }.take(10)

private fun Throwable.isReachFailure(): Boolean = causes().any {
    it is ConnectException || it is UnknownHostException || it is NoRouteToHostException || it is SocketTimeoutException
}
