package xyz.frentzel.caret.core.log

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.slf4j.LoggerFactory

class AndroidLogProviderTest {

    @Test
    fun slf4jFindsTheInAppProvider() {
        // A missing or misnamed services file makes SLF4J fall back to its no-op logger.
        assertTrue(LoggerFactory.getILoggerFactory() is AndroidLoggerFactory)
        assertTrue(LoggerFactory.getLogger("net.schmizz.sshj.DefaultConfig") is AndroidLogger)
    }

    @Test
    fun tagIsTheSimpleNameCutTo23Characters() {
        assertEquals("DefaultConfig", logTagFor("net.schmizz.sshj.DefaultConfig"))
        assertEquals("TransportImpl", logTagFor("TransportImpl"))
        assertEquals(
            "KeyedAuthMethodWithAVer",
            logTagFor("net.schmizz.sshj.userauth.method.KeyedAuthMethodWithAVeryLongName"),
        )
        assertEquals("sshj", logTagFor("net.schmizz."))
    }

    @Test
    fun loggersAreCachedPerName() {
        val factory = AndroidLoggerFactory()
        assertTrue(factory.getLogger("a.B") === factory.getLogger("a.B"))
    }
}
