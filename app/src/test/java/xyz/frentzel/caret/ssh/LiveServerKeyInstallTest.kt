package xyz.frentzel.caret.ssh

import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.junit.runners.Parameterized
import xyz.frentzel.caret.testing.EachBackend
import xyz.frentzel.caret.testing.HostKeyAnswerer
import xyz.frentzel.caret.testing.OpenSshServer
import xyz.frentzel.caret.testing.SampleData
import xyz.frentzel.caret.testing.TestSshServer
import xyz.frentzel.caret.testing.verifierIn

/** Replacing a server's Keys for real: where they go, and that a mistake never locks the user out. */
@RunWith(Parameterized::class)
class LiveServerKeyInstallTest(backendName: String) : EachBackend(backendName) {
    @get:Rule val server = TestSshServer()
    @get:Rule val openSsh = OpenSshServer(runCommands = true)
    @get:Rule val keyCommands = OpenSshServer(runCommands = true, forceCommand = false)
    @get:Rule val dir = TemporaryFolder()

    private val gate = HostVerificationGate()
    private val answerer = HostKeyAnswerer(gate)
    private val old = generateKeyPair(GeneratedKeyAlgorithm.ED25519, "old")
    private val new = generateKeyPair(GeneratedKeyAlgorithm.ED25519, "new")
    private val installer by lazy {
        KeyInstaller(backend, KeyboardInteractiveGate(), gate, SignatureLog.None) { verifierIn(dir.root, gate, it) }
    }
    private val home get() = File(dir.root, "home")
    private val keysFile get() = File(home, ".ssh/authorized_keys")

    @Before
    fun setUp() {
        home.mkdir()
        server.home = home
    }

    @After
    fun tearDown() = answerer.close()

    private fun login(key: GeneratedKey) = AuthMethod.PrivateKey(key.privateKeyPem, null)

    private fun spec(auth: AuthMethod) = ConnectionSpec("127.0.0.1", server.port, "root", auth, hostId = null)

    private fun fileOf(vararg keys: GeneratedKey) = AuthorizedKeys.parse(keys.joinToString("\n") { it.publicKeyLine })

    private fun KeyInstaller.install(spec: ConnectionSpec, keys: AuthorizedKeys, newLogin: AuthMethod? = null, seen: KeyCheckResult.Found? = null) =
        install(spec, keys.text.toRaw(), newLogin, seen)

    private fun authorizeOld() {
        keysFile.parentFile!!.mkdirs()
        keysFile.writeText(old.publicKeyLine + "\n")
    }

    private fun mode(file: File) = PosixFilePermissions.toString(Files.getPosixFilePermissions(file.toPath()))

    @Test
    fun `the new Keys replace the old, and nothing is left beside them`() {
        authorizeOld()
        assertEquals(KeyInstallResult.Installed(keysFile.path, withKey = true), installer.install(spec(login(old)), fileOf(old, new)))
        assertEquals(fileOf(old, new).text, keysFile.readText())
        assertEquals("rw-------", mode(keysFile))
        assertEquals(listOf("authorized_keys"), keysFile.parentFile!!.list()!!.toList())
    }

    @Test
    fun `the first Keys of an account that signs in with a Password`() {
        server.passwords["root"] = "pw"
        assertEquals(KeyInstallResult.Installed(keysFile.path, withKey = true), installer.install(spec(AuthMethod.Password("pw")), fileOf(new), login(new)))
        assertEquals("rwx------", mode(keysFile.parentFile!!))
        assertEquals(KeyInstallResult.Installed(keysFile.path, withKey = false), installer.install(spec(AuthMethod.Password("pw")), fileOf(new)))
    }

    @Test
    fun `Keys that would lock the user out are taken back`() {
        authorizeOld()
        val failed = installer.install(spec(login(old)), fileOf(new)) as KeyInstallResult.Failed
        assertTrue(failed.message, failed.message.startsWith("The old Keys are back."))
        assertEquals(old.publicKeyLine + "\n", keysFile.readText())
        assertEquals(listOf("authorized_keys"), keysFile.parentFile!!.list()!!.toList())
    }

    @Test
    fun `without a file before, taking them back leaves none`() {
        server.passwords["root"] = "pw"
        server.keysFile = "somewhere/else"
        val failed = installer.install(spec(AuthMethod.Password("pw")), fileOf(new), login(new)) as KeyInstallResult.Failed
        assertTrue(failed.message, failed.message.startsWith("The old Keys are back."))
        assertFalse(keysFile.exists())
    }

    @Test
    fun `a File that can't be written changes nothing, and says why`() {
        authorizeOld()
        File(home, ".ssh/authorized_keys.caret-new").mkdir()
        val failed = installer.install(spec(login(old)), fileOf(old, new)) as KeyInstallResult.Failed
        assertTrue(failed.message, failed.message.startsWith("Not changed. The Server said: "))
        assertEquals(old.publicKeyLine + "\n", keysFile.readText())
    }

    @Test
    fun `a server that runs no commands, or no shell, is left alone`() {
        server.passwords["root"] = "pw"
        server.home = null
        val refused = installer.install(spec(AuthMethod.Password("pw")), fileOf(new)) as KeyInstallResult.Failed
        assertTrue(refused.message, refused.message.startsWith("The Server didn't confirm the change."))
        server.answerTo = "Unknown command\n"
        val odd = installer.install(spec(AuthMethod.Password("pw")), fileOf(new)) as KeyInstallResult.Failed
        assertTrue(odd.message, odd.message.startsWith("The Server didn't confirm the change."))
    }

    @Test
    fun `text from a startup file doesn't hide the answer, so a bad change is still taken back`() {
        authorizeOld()
        server.startupPrints = "Welcome! "
        val failed = installer.install(spec(login(old)), fileOf(new)) as KeyInstallResult.Failed
        assertTrue(failed.message, failed.message.startsWith("The old Keys are back."))
        assertEquals(old.publicKeyLine + "\n", keysFile.readText())
        assertEquals(KeyInstallResult.Installed(keysFile.path, withKey = true), installer.install(spec(login(old)), fileOf(old, new)))
    }

    @Test
    fun `a Jump Host that refuses its Password is not blamed on the server's Key`() {
        val hop = ProxyHop("127.0.0.1", server.port, "root", AuthMethod.Password("wrong"))
        val failed = installer.install(spec(login(old)).copy(proxyHops = listOf(hop)), fileOf(new)) as KeyInstallResult.Failed
        assertTrue(failed.message, "Username or Password" in failed.message)
    }

    private fun check(auth: AuthMethod = login(old)) = installer.check(spec(auth)) as KeyCheckResult.Found

    @Test
    fun `a check reads the Keys and changes nothing, and the replacement needs no third login`() {
        authorizeOld()
        val before = "# mine\n\nssh-dss AAAA x\n${old.publicKeyLine}\ncaret-end\n"
        keysFile.writeText(before)
        check().use { seen ->
            assertEquals(keysFile.path, seen.path)
            assertEquals(listOf("old"), seen.keys.keys.map { it.comment })
            assertEquals(listOf("ssh-dss AAAA x", "caret-end"), seen.keys.unknown)
            assertEquals(before, keysFile.readText())
            // The first login is over: only the check's own connection can still do it.
            val result = installer.install(spec(AuthMethod.Password("wrong")), fileOf(old, new), login(new), seen)
            assertEquals(KeyInstallResult.Installed(keysFile.path, withKey = true), result)
        }
        assertEquals(fileOf(old, new).text, keysFile.readText())
    }

    @Test
    fun `one Key is added and removed again, and every other byte stays`() {
        val before = "# r\u00e9mi\r\nssh-dss AAAA x\r\n".toByteArray(Charsets.ISO_8859_1) + "${old.publicKeyLine} \u00c5\n".toByteArray()
        keysFile.parentFile!!.mkdirs()
        keysFile.writeBytes(before)
        fun change(action: KeyAction, auth: AuthMethod) = check(auth).let { seen ->
            installer.install(spec(auth), KeyEdit(action, fileOf(new)).applyTo(seen.raw!!), seen = seen)
        }
        assertEquals(KeyInstallResult.Installed(keysFile.path, withKey = true), change(KeyAction.ADD, login(old)))
        assertArrayEquals(before + "${new.publicKeyLine}\n".toByteArray(), keysFile.readBytes())
        check(login(new)).close()
        assertEquals(KeyInstallResult.Installed(keysFile.path, withKey = true), change(KeyAction.REMOVE, login(old)))
        assertArrayEquals(before, keysFile.readBytes())
    }

    @Test
    fun `the last Key can go too, and one be added again`() {
        authorizeOld()
        server.passwords["root"] = "pw"
        val password = AuthMethod.Password("pw")
        fun change(action: KeyAction) = check(password).let { installer.install(spec(password), KeyEdit(action, fileOf(old)).applyTo(it.raw!!), seen = it) }
        assertEquals(KeyInstallResult.Installed(keysFile.path, withKey = false), change(KeyAction.REMOVE))
        assertEquals("", keysFile.readText())
        assertEquals(KeyInstallResult.Installed(keysFile.path, withKey = false), change(KeyAction.ADD))
        assertEquals(old.publicKeyLine + "\n", keysFile.readText())
    }

    @Test
    fun `the Key Caret signs in with can't be removed by accident`() {
        authorizeOld()
        val seen = check()
        val failed = installer.install(spec(login(old)), KeyEdit(KeyAction.REMOVE, fileOf(old)).applyTo(seen.raw!!), seen = seen) as KeyInstallResult.Failed
        assertTrue(failed.message, failed.message.startsWith("The old Keys are back."))
        assertEquals(old.publicKeyLine + "\n", keysFile.readText())
    }

    @Test
    fun `a File that changed after the check stays`() {
        authorizeOld()
        val seen = check()
        keysFile.appendText(generateKeyPair(GeneratedKeyAlgorithm.ED25519, "colleague").publicKeyLine + "\n")
        val now = keysFile.readText()
        val failed = installer.install(spec(login(old)), fileOf(old, new), seen = seen) as KeyInstallResult.Failed
        assertTrue(failed.message, "no longer the one you checked" in failed.message)
        assertEquals(now, keysFile.readText())
    }

    @Test
    fun `two saved servers for one account both end up with the new Keys`() {
        authorizeOld()
        val direct = check()
        val again = check()
        assertTrue(installer.install(spec(login(old)), fileOf(old, new), seen = direct) is KeyInstallResult.Installed)
        assertEquals(KeyInstallResult.Installed(keysFile.path, withKey = true), installer.install(spec(login(old)), fileOf(old, new), seen = again))
        assertEquals(fileOf(old, new).text, keysFile.readText())
    }

    @Test
    fun `two saved servers for one account both switch to the new Key, also after their connections are gone`() {
        authorizeOld()
        val both = listOf(check(), check())
        both.forEach { it.close() }
        val results = both.map { installer.install(spec(login(old)), fileOf(new), login(new), it) }
        assertEquals(List(2) { KeyInstallResult.Installed(keysFile.path, withKey = true) }, results)
        assertEquals(fileOf(new).text, keysFile.readText())
    }

    @Test
    fun `a login that fails with either Key is explained by the saved one`() {
        authorizeOld()
        val seen = check()
        seen.close()
        keysFile.writeText("")
        val failed = installer.install(spec(AuthMethod.Password("wrong")), fileOf(new), login(new), seen) as KeyInstallResult.Failed
        assertTrue(failed.message, failed.message.startsWith("Not changed. ") && "Password" in failed.message)
        assertEquals("", keysFile.readText())
    }

    @Test
    fun `a check whose connection is gone signs in again`() {
        authorizeOld()
        val seen = check()
        seen.close()
        assertEquals(KeyInstallResult.Installed(keysFile.path, withKey = true), installer.install(spec(login(old)), fileOf(old, new), seen = seen))
    }

    @Test
    fun `no File and an empty one are both no Keys, but not the same`() {
        server.passwords["root"] = "pw"
        val none = check(AuthMethod.Password("pw"))
        assertTrue(none.keys.keys.isEmpty() && none.keys.unknown.isEmpty())
        keysFile.parentFile!!.mkdirs()
        keysFile.writeText("")
        val failed = installer.install(spec(AuthMethod.Password("pw")), fileOf(new), seen = none)
        assertTrue("$failed", failed is KeyInstallResult.Failed)
        assertEquals("", keysFile.readText())
        check(AuthMethod.Password("pw")).use { assertTrue(it.keys.keys.isEmpty()) }
    }

    @Test
    fun `a File that can't be read is an error, never no Keys`() {
        server.passwords["root"] = "pw"
        keysFile.mkdirs()
        val failed = installer.check(spec(AuthMethod.Password("pw"))) as KeyCheckResult.Failed
        assertTrue(failed.message, failed.message.startsWith("Not checked. The Server said: cat: "))
        server.home = null
        val refused = installer.check(spec(AuthMethod.Password("pw"))) as KeyCheckResult.Failed
        assertEquals("Not checked. The Server didn't show its Keys.", refused.message)
    }

    @Test
    fun `text from a startup file isn't taken for the server's Keys`() {
        authorizeOld()
        server.startupPrints = "Welcome! "
        check().use { assertEquals(old.publicKeyLine + "\n", it.raw) }
    }

    @Test
    fun `OpenSSH shows its Keys`() {
        File(openSsh.home, ".ssh/authorized_keys").apply { parentFile!!.mkdirs(); writeText(old.publicKeyLine + "\n") }
        val spec = ConnectionSpec("127.0.0.1", openSsh.port, openSsh.user, login(old), hostId = null)
        (installer.check(spec) as KeyCheckResult.Found).use { seen ->
            assertEquals(listOf("old"), seen.keys.keys.map { it.comment })
            val result = installer.install(spec, fileOf(old, new), seen = seen)
            assertTrue("$result", result is KeyInstallResult.Installed)
        }
    }

    @Test
    fun `a rejected login changes nothing`() {
        authorizeOld()
        val failed = installer.install(spec(login(new)), fileOf(new)) as KeyInstallResult.Failed
        assertEquals("Not changed. Authentication failed: the Server rejected that Username or Key.", failed.message)
        assertEquals(0, server.commands.size)
    }

    @Test
    fun `a link stays a link`() {
        val real = File(home, "dotfiles/keys").apply { parentFile!!.mkdirs(); writeText(old.publicKeyLine + "\n") }
        keysFile.parentFile!!.mkdirs()
        Files.createSymbolicLink(keysFile.toPath(), real.toPath())
        assertEquals(KeyInstallResult.Installed(real.path, withKey = true), installer.install(spec(login(old)), fileOf(old, new)))
        assertTrue(Files.isSymbolicLink(keysFile.toPath()))
        assertEquals(fileOf(old, new).text, real.readText())
    }

    @Test
    fun `half a File is never installed`() {
        authorizeOld()
        val command = installCommand(dropbear = false, size = 1000)
        val process = ProcessBuilder("sh", "-c", command).apply { environment()["HOME"] = home.path }.start()
        process.outputStream.use { it.write("cut off".toByteArray()) }
        assertEquals("caret-unchanged", process.inputStream.bufferedReader().readText().trim())
        assertEquals(old.publicKeyLine + "\n", keysFile.readText())
    }

    /** Where a Dropbear server's command put the Keys, run with the test's own `/etc` holding [marker]. */
    private fun onDropbear(root: Boolean, marker: String?): String {
        val etc = File(home, "etc").apply { deleteRecursively(); File(this, "dropbear").mkdirs() }
        marker?.let { File(etc, it).writeText("") }
        val programs = File(dir.root, "bin").apply { mkdir() }
        File(programs, "id").apply { writeText("#!/bin/sh\necho ${if (root) 0 else 1000}\n"); setExecutable(true) }
        val text = new.publicKeyLine
        val process = ProcessBuilder("sh", "-c", installCommand(dropbear = true, size = text.length).replace("/etc/", "${etc.path}/")).apply {
            environment()["HOME"] = home.path
            environment()["PATH"] = "$programs:" + environment()["PATH"]
        }.start()
        process.outputStream.use { it.write(text.toByteArray()) }
        return process.inputStream.bufferedReader().readText().trim().substringAfter(' ').removePrefix(home.path)
    }

    @Test
    fun `OpenWrt's root has its Keys in etc dropbear, every other Dropbear user in the home folder`() {
        assertEquals("/etc/dropbear/authorized_keys", onDropbear(root = true, "openwrt_release"))
        assertEquals("/etc/dropbear/authorized_keys", onDropbear(root = true, "dropbear/authorized_keys"))
        assertEquals("/.ssh/authorized_keys", onDropbear(root = true, null))
        assertEquals("/.ssh/authorized_keys", onDropbear(root = false, "openwrt_release"))
    }

    @Test
    fun `a server is Dropbear by its own word`() {
        authorizeOld()
        installer.install(spec(login(old)), fileOf(old))
        assertTrue(server.commands.isNotEmpty() && server.commands.none { "/etc/dropbear" in it })
        server.commands.clear()
        server.setVersion("dropbear_2024.86")
        installer.install(spec(login(old)), fileOf(old))
        val onFiles = server.commands.filter { "authorized_keys" in it }
        assertTrue(onFiles.isNotEmpty() && onFiles.all { "/etc/dropbear" in it })
    }

    @Test
    fun `OpenSSH takes the new Keys, and gives back the old`() {
        val file = File(openSsh.home, ".ssh/authorized_keys").apply { parentFile!!.mkdirs(); writeText(old.publicKeyLine + "\n") }
        val spec = ConnectionSpec("127.0.0.1", openSsh.port, openSsh.user, login(old), hostId = null)
        assertEquals(KeyInstallResult.Installed(file.path, withKey = true), installer.install(spec, fileOf(new), login(new)))
        assertEquals(new.publicKeyLine, file.readText().trim())
        val failed = installer.install(spec.copy(authMethod = login(new)), AuthorizedKeys.parse(SampleData.ED25519)) as KeyInstallResult.Failed
        assertTrue(failed.message, failed.message.startsWith("The old Keys are back."))
        assertEquals(new.publicKeyLine, file.readText().trim())
    }

    /** It signs in, so only trying to use the login shows it. */
    @Test
    fun `a Key whose options leave it no Shell is taken back`() {
        val before = "command=\"${keyCommands.sessionCommand}\" ${old.publicKeyLine}\n"
        val file = File(keyCommands.home, ".ssh/authorized_keys").apply { parentFile!!.mkdirs(); writeText(before) }
        val spec = ConnectionSpec("127.0.0.1", keyCommands.port, keyCommands.user, login(old), hostId = null)
        val limited = AuthorizedKeys.parse("restrict,command=\"echo backups only\" ${new.publicKeyLine}")
        val failed = installer.install(spec, limited, login(new))
        assertTrue("$failed", failed is KeyInstallResult.Failed && failed.message.startsWith("The old Keys are back."))
        assertEquals(before, file.readText())
    }
}
