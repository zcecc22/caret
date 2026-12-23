package xyz.frentzel.caret.core.db

import android.app.Application
import android.database.DatabaseUtils
import android.database.sqlite.SQLiteConstraintException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import xyz.frentzel.caret.core.db.entities.CredentialEntity
import xyz.frentzel.caret.core.db.entities.GroupEntity
import xyz.frentzel.caret.core.db.entities.HostEntity

/**
 * The DAOs on a real in-memory SQLite, foreign keys enforced. The delete cases are the ones the
 * MainActivity delete flow relies on; see hostDeleteBlockReason's doc for why RESTRICT is
 * pre-checked and not caught.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
// Robolectric would otherwise install Conscrypt JVM-wide, ahead of the providers the sshj tests use.
@ConscryptMode(ConscryptMode.Mode.OFF)
class DaoTest {
    private val db = CaretDatabase(RuntimeEnvironment.getApplication(), name = null)
    private val hosts = db.hostDao
    private val credentials = db.credentialDao
    private val groups = db.groupDao

    @After
    fun close() = db.close()

    private suspend fun insertCredential(label: String? = null, createdAt: Long = 0L): Long =
        credentials.insert(
            CredentialEntity(
                type = "PASSWORD", label = label, keystoreAlias = null, secretIv = null, secretCiphertext = null,
                passphraseIv = null, passphraseCiphertext = null, publicKeyText = null, createdAt = createdAt,
            ),
        )

    private suspend fun insertHost(credentialId: Long, proxyJumpHostId: Long? = null, label: String? = null): Long =
        hosts.insert(
            HostEntity(
                label = label ?: "host-$credentialId-$proxyJumpHostId", hostname = "10.0.0.1", port = 22, username = "u",
                credentialId = credentialId, lastConnectedAt = null, createdAt = 0L, proxyJumpHostId = proxyJumpHostId,
            ),
        )

    @Test
    fun getProxyJumpDependents_findsHostsThatJumpThroughIt() = runBlocking {
        val credentialId = insertCredential()
        val bastionId = insertHost(credentialId)
        val dependentId = insertHost(credentialId, proxyJumpHostId = bastionId)

        assertEquals(listOf(dependentId), hosts.getProxyJumpDependents(bastionId).map { it.id })
        assertEquals(emptyList<HostEntity>(), hosts.getProxyJumpDependents(dependentId))
    }

    @Test
    fun deletingAHostWithADependent_violatesTheRestrictForeignKey() = runBlocking {
        val credentialId = insertCredential()
        val bastionId = insertHost(credentialId)
        insertHost(credentialId, proxyJumpHostId = bastionId)
        val bastion = hosts.getById(bastionId)!!

        assertThrows(SQLiteConstraintException::class.java) { runBlocking { hosts.delete(bastion) } }
        assertNotNull(hosts.getById(bastionId))
    }

    @Test
    fun deletingACredentialAHostUses_violatesTheRestrictForeignKey() = runBlocking {
        val credentialId = insertCredential()
        insertHost(credentialId)

        assertThrows(SQLiteConstraintException::class.java) {
            runBlocking { credentials.delete(credentials.getById(credentialId)!!) }
        }
        assertEquals(1, hosts.countHostsUsingCredential(credentialId))
    }

    @Test
    fun aHostNeedsAnExistingCredential() {
        assertThrows(SQLiteConstraintException::class.java) { runBlocking { insertHost(credentialId = 99) } }
    }

    @Test
    fun countOtherHostsUsingCredential_countsOnlyOtherHosts() = runBlocking {
        val credentialId = insertCredential()
        val firstHostId = insertHost(credentialId)
        assertEquals(0, hosts.countOtherHostsUsingCredential(credentialId, firstHostId))

        insertHost(credentialId)
        assertEquals(1, hosts.countOtherHostsUsingCredential(credentialId, firstHostId))
    }

    @Test
    fun deletingAHostWithAnUnsharedCredential_removesBothRows() = runBlocking {
        val credentialId = insertCredential()
        val hostId = insertHost(credentialId)

        hosts.delete(hosts.getById(hostId)!!)
        if (hosts.countOtherHostsUsingCredential(credentialId, hostId) == 0) {
            credentials.getById(credentialId)?.let { credentials.delete(it) }
        }

        assertNull(hosts.getById(hostId))
        assertNull(credentials.getById(credentialId))
    }

    @Test
    fun updatesWriteOnlyTheirColumns() = runBlocking {
        val credentialId = insertCredential(label = "old")
        val hostId = insertHost(credentialId)

        credentials.setLabel(credentialId, "new")
        credentials.setCertificate(credentialId, "cert")
        credentials.setSignatureConfirmation(credentialId, xyz.frentzel.caret.core.db.entities.SignatureConfirmation.FIVE_MINUTES)
        hosts.touchLastConnected(hostId, 42L)

        val credential = credentials.getById(credentialId)!!
        assertEquals(Triple("new", "cert", true), Triple(credential.label, credential.certificate, credential.confirmEachSignature))
        assertEquals(300, credential.signaturePeriodSeconds)
        val host = hosts.getById(hostId)!!
        assertEquals(42L, host.lastConnectedAt)

        hosts.update(host.copy(port = 2200, username = "root"))
        assertEquals(2200 to "root", hosts.getById(hostId)!!.let { it.port to it.username })

        assertEquals(false, host.allowLegacyAlgorithms)
        hosts.update(host.copy(allowLegacyAlgorithms = true))
        assertEquals(true, hosts.getById(hostId)!!.allowLegacyAlgorithms)
    }

    @Test
    fun queriesSortAsBefore() = runBlocking {
        val credentialId = insertCredential()
        insertCredential(label = "newer", createdAt = 10L)
        insertHost(credentialId, label = "beta")
        val alpha = insertHost(credentialId, label = "Alpha")
        val gamma = insertHost(credentialId, label = "gamma")
        hosts.touchLastConnected(alpha, 1L)
        hosts.touchLastConnected(gamma, 2L)

        assertEquals(listOf("Alpha", "beta", "gamma"), hosts.observeAll().first().map { it.label })
        assertEquals(listOf("gamma", "Alpha"), hosts.observeRecents().first().map { it.label })
        assertEquals(listOf("gamma"), hosts.observeRecents(limit = 1).first().map { it.label })
        assertEquals(listOf("newer", null), credentials.observeAll().first().map { it.label })
    }

    @Test
    fun groups_alphabeticalAndUngroupingOnDelete() = runBlocking {
        val credentialId = insertCredential()
        val b = groups.insert(GroupEntity(name = "b", color = 1))
        val a = groups.insert(GroupEntity(name = "A", color = 2))
        val hostId = insertHost(credentialId)
        hosts.update(hosts.getById(hostId)!!.copy(groupId = a))

        assertEquals(listOf("A", "b"), groups.observeAll().first().map { it.name })

        groups.delete(groups.observeAll().first().first { it.id == a })
        assertNull(hosts.getById(hostId)!!.groupId)
        assertEquals(listOf(b), groups.observeAll().first().map { it.id })
    }

    @Test
    fun agentKeys_roundTripInTheirPickedOrder() = runBlocking {
        val login = insertCredential()
        val k1 = insertCredential(label = "k1")
        val k2 = insertCredential(label = "k2")
        val hostId = hosts.insert(hosts.getById(insertHost(login))!!.copy(id = 0, agentKeyIds = listOf(k2, k1)))

        assertEquals(listOf(k2, k1), hosts.getById(hostId)!!.agentKeyIds)
        assertEquals(listOf(k2, k1), hosts.observeAll().first().first { it.id == hostId }.agentKeyIds)

        hosts.update(hosts.getById(hostId)!!.copy(agentKeyIds = listOf(k1)))
        assertEquals(listOf(k1), hosts.getById(hostId)!!.agentKeyIds)
    }

    @Test
    fun agentKeys_aDeletedKeyLeavesEveryHostsList() = runBlocking {
        val login = insertCredential()
        val forwarded = insertCredential(label = "fwd")
        val hostId = insertHost(login)
        hosts.update(hosts.getById(hostId)!!.copy(agentKeyIds = listOf(forwarded)))

        credentials.delete(credentials.getById(forwarded)!!)

        assertEquals(emptyList<Long>(), hosts.getById(hostId)!!.agentKeyIds)
    }

    @Test
    fun agentKeys_anIdThatNoLongerExistsIsDropped() = runBlocking {
        val login = insertCredential()
        val hostId = insertHost(login)

        hosts.update(hosts.getById(hostId)!!.copy(agentKeyIds = listOf(login, 999)))

        assertEquals(listOf(login), hosts.getById(hostId)!!.agentKeyIds)
    }

    @Test
    fun deletingAHostDeletesItsAgentKeyRowsButNotTheKeys() = runBlocking {
        val login = insertCredential()
        val forwarded = insertCredential()
        val hostId = insertHost(login)
        hosts.update(hosts.getById(hostId)!!.copy(agentKeyIds = listOf(forwarded)))

        hosts.delete(hosts.getById(hostId)!!)

        assertNotNull(credentials.getById(forwarded))
        assertEquals(0L, db.readableDatabase.let { DatabaseUtils.queryNumEntries(it, "host_agent_keys") })
    }

    @Test
    fun observersSeeEachCommittedWrite() = runBlocking {
        val credentialId = insertCredential()
        val sizes = mutableListOf<Int>()
        val firstSeen = CompletableDeferred<Unit>()
        val collector = launch(Dispatchers.Default) {
            hosts.observeAll().take(2).collect {
                sizes += it.size
                firstSeen.complete(Unit)
            }
        }
        withTimeout(5_000) { firstSeen.await() }
        insertHost(credentialId)
        withTimeout(5_000) { collector.join() }

        assertEquals(listOf(0, 1), sizes)
    }
}
