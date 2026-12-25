package xyz.frentzel.caret.testing

import java.io.InputStream
import java.io.OutputStream
import kotlin.concurrent.thread
import org.apache.sshd.server.Environment
import org.apache.sshd.server.ExitCallback
import org.apache.sshd.server.channel.ChannelSession
import org.apache.sshd.server.command.Command

/** As [TestSshServer.answerTo]: a command that prints nothing and never ends. */
const val SILENCE = "(silence)"

/** A server command that prints [text] and ends. */
internal class ProcessListing(private val text: String) : Command {
    private lateinit var out: OutputStream
    private lateinit var exit: ExitCallback

    override fun setInputStream(stream: InputStream) = Unit

    override fun setOutputStream(stream: OutputStream) {
        out = stream
    }

    override fun setErrorStream(stream: OutputStream) = Unit

    override fun setExitCallback(callback: ExitCallback) {
        exit = callback
    }

    override fun start(channel: ChannelSession, env: Environment) {
        if (text == SILENCE) return
        thread(isDaemon = true, name = "test-command") {
            out.write(text.toByteArray())
            out.flush()
            exit.onExit(0)
        }
    }

    override fun destroy(channel: ChannelSession) = Unit
}
