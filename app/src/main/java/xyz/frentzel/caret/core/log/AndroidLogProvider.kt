package xyz.frentzel.caret.core.log

import android.util.Log
import java.util.concurrent.ConcurrentHashMap
import org.slf4j.ILoggerFactory
import org.slf4j.IMarkerFactory
import org.slf4j.Logger
import org.slf4j.Marker
import org.slf4j.event.Level
import org.slf4j.helpers.BasicMarkerFactory
import org.slf4j.helpers.LegacyAbstractLogger
import org.slf4j.helpers.MessageFormatter
import org.slf4j.helpers.NOPMDCAdapter
import org.slf4j.spi.MDCAdapter
import org.slf4j.spi.SLF4JServiceProvider
import xyz.frentzel.caret.BuildConfig

/**
 * The SLF4J 2.x binding sshj logs through: every logger forwards to [android.util.Log]. Found by
 * `ServiceLoader` through `META-INF/services/org.slf4j.spi.SLF4JServiceProvider`.
 *
 * Levels: info and above always; debug in debug builds only; trace only when switched on per tag
 * with `adb shell setprop log.tag.<tag> VERBOSE`.
 */
class AndroidLogProvider : SLF4JServiceProvider {
    private val loggerFactory = AndroidLoggerFactory()
    private val markerFactory = BasicMarkerFactory()
    private val mdcAdapter = NOPMDCAdapter()

    override fun getLoggerFactory(): ILoggerFactory = loggerFactory
    override fun getMarkerFactory(): IMarkerFactory = markerFactory
    override fun getMDCAdapter(): MDCAdapter = mdcAdapter
    override fun getRequestedApiVersion(): String = "2.0.99"
    override fun initialize() = Unit
}

internal class AndroidLoggerFactory : ILoggerFactory {
    private val loggers = ConcurrentHashMap<String, Logger>()

    override fun getLogger(name: String): Logger =
        loggers.computeIfAbsent(name) { AndroidLogger(it, BuildConfig.DEBUG) }
}

/** Android tags are capped at 23 characters: the logger's simple class name, cut to fit. */
internal fun logTagFor(loggerName: String): String =
    loggerName.substringAfterLast('.').ifEmpty { "sshj" }.take(MAX_TAG_LENGTH)

private const val MAX_TAG_LENGTH = 23

internal class AndroidLogger(loggerName: String, private val debugBuild: Boolean) :
    LegacyAbstractLogger() {
    private val tag = logTagFor(loggerName)

    init {
        name = loggerName
    }

    override fun isTraceEnabled() = Log.isLoggable(tag, Log.VERBOSE)
    override fun isDebugEnabled() = debugBuild || Log.isLoggable(tag, Log.DEBUG)
    override fun isInfoEnabled() = true
    override fun isWarnEnabled() = true
    override fun isErrorEnabled() = true

    override fun getFullyQualifiedCallerName(): String? = null

    override fun handleNormalizedLoggingCall(
        level: Level,
        marker: Marker?,
        messagePattern: String?,
        arguments: Array<out Any?>?,
        throwable: Throwable?,
    ) {
        val message = MessageFormatter.basicArrayFormat(messagePattern, arguments)
        val text = if (throwable == null) message else message + '\n' + Log.getStackTraceString(throwable)
        Log.println(priorityOf(level), tag, text)
    }
}

internal fun priorityOf(level: Level): Int =
    when (level) {
        Level.TRACE -> Log.VERBOSE
        Level.DEBUG -> Log.DEBUG
        Level.INFO -> Log.INFO
        Level.WARN -> Log.WARN
        Level.ERROR -> Log.ERROR
    }
