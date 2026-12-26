package xyz.frentzel.caret.ssh.sshj

import android.util.Log
import java.nio.charset.Charset
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import net.schmizz.sshj.common.Message
import net.schmizz.sshj.common.SSHPacket
import net.schmizz.sshj.connection.Connection
import net.schmizz.sshj.connection.channel.OpenFailException
import net.schmizz.sshj.connection.channel.direct.SessionChannel
import net.schmizz.sshj.connection.channel.forwarded.AbstractForwardedChannel
import net.schmizz.sshj.connection.channel.forwarded.ForwardedChannelOpener

private const val LOG_TAG = "AgentForwarding"
private const val AGENT_CHANNEL_TYPE = "auth-agent@openssh.com"
private const val AGENT_REQUEST = "auth-agent-req@openssh.com"
private const val MAX_AGENT_CHANNELS = 4
/** Sentinel for "the open packet never yielded a recipient", so no open failure can be addressed. */
private const val NO_RECIPIENT = -1

/** `open()` -> `allocatePTY` -> [requestAgentForwarding] -> `startShell()`; a later request trips `checkReuse`. */
internal class AgentForwardingSession(connection: Connection, remoteCharset: Charset) :
    SessionChannel(connection, remoteCharset) {
    /**
     * Throws when the server refuses, which `AllowAgentForwarding no` does routinely. The caller
     * must catch and carry on without forwarding - letting this escape would turn the per-host
     * toggle into "this host no longer connects".
     */
    fun requestAgentForwarding() {
        sendChannelRequest(AGENT_REQUEST, true, null).await(conn.timeoutMs.toLong(), TimeUnit.MILLISECONDS)
    }
}

internal class AgentChannel(
    connection: Connection,
    recipient: Int,
    remoteWindow: Long,
    remoteMaxPacket: Long,
    private val onFinished: (AgentChannel) -> Unit,
) : AbstractForwardedChannel(connection, AGENT_CHANNEL_TYPE, recipient, remoteWindow, remoteMaxPacket, "", 0) {
    override fun finishOff() {
        onFinished(this)
        super.finishOff()
    }
}

/**
 * [handleOpen] runs on sshj's single transport reader thread, so it only parses, counts and hands
 * off. [handOff] must return promptly and must not block.
 *
 * The open message for this type carries no type-specific data, so unlike `X11Forwarder` nothing
 * is read after the three standard fields; reading more would kill the transport.
 */
internal class AgentChannelOpener(
    private val connection: Connection,
    private val handOff: (AgentChannel) -> Unit,
) : ForwardedChannelOpener {
    private val live = ConcurrentHashMap.newKeySet<AgentChannel>()

    override fun getChannelType(): String = AGENT_CHANNEL_TYPE

    override fun handleOpen(buf: SSHPacket) {
        var recipient = NO_RECIPIENT
        var channel: AgentChannel? = null
        runCatching {
            recipient = buf.readUInt32AsInt()
            val window = buf.readUInt32()
            val maxPacket = buf.readUInt32()
            val opened = AgentChannel(connection, recipient, window, maxPacket) { live.remove(it) }
            channel = opened
            if (live.size >= MAX_AGENT_CHANNELS) {
                connection.refuseChannel(recipient, OpenFailException.Reason.RESOURCE_SHORTAGE)
            } else {
                live.add(opened)
                // Hand off before confirming, and keep it that way: `confirm()` is what attaches the
                // channel, so a throw after it would strand an attached channel nobody serves. An
                // open failure sent after a confirmation is the worse protocol violation.
                handOff(opened)
                opened.confirm()
            }
        }.onFailure {
            Log.d(LOG_TAG, "agent channel open failed: ${it.javaClass.simpleName}")
            channel?.let(live::remove)
            if (recipient != NO_RECIPIENT) {
                runCatching {
                    connection.refuseChannel(recipient, OpenFailException.Reason.CONNECT_FAILED)
                }
            }
        }
    }
}

/**
 * sshj's own message lacks the language field (RFC 4254, 5.1), and a server may end the whole
 * connection over that: OpenSSH does.
 */
private fun Connection.refuseChannel(recipient: Int, reason: OpenFailException.Reason) {
    val packet = SSHPacket(Message.CHANNEL_OPEN_FAILURE)
    packet.putUInt32(recipient.toLong() and 0xFFFFFFFFL)
    packet.putUInt32(reason.code.toLong())
    packet.putString("")
    packet.putString("")
    transport.write(packet)
}
