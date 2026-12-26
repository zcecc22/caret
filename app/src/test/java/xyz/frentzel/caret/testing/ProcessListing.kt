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

/** Runs [command] for real, with [home] as its home folder: it must touch nothing outside it. */
internal class ShellCommand(private val command: String, private val home: java.io.File) : Command {
    private lateinit var input: InputStream
    private lateinit var out: OutputStream
    private lateinit var exit: ExitCallback
    private var process: Process? = null

    override fun setInputStream(stream: InputStream) {
        input = stream
    }

    override fun setOutputStream(stream: OutputStream) {
        out = stream
    }

    override fun setErrorStream(stream: OutputStream) = Unit

    override fun setExitCallback(callback: ExitCallback) {
        exit = callback
    }

    override fun start(channel: ChannelSession, env: Environment) {
        check(home.isDirectory)
        val running = ProcessBuilder("sh", "-c", command).directory(home).apply {
            environment()["HOME"] = home.path
        }.start().also { process = it }
        thread(isDaemon = true, name = "test-command-input") {
            runCatching { running.outputStream.use { input.copyTo(it) } }
        }
        thread(isDaemon = true, name = "test-command") {
            runCatching { running.inputStream.copyTo(out) }
            runCatching { out.flush() }
            exit.onExit(running.waitFor())
        }
    }

    override fun destroy(channel: ChannelSession) {
        process?.destroy()
    }
}
