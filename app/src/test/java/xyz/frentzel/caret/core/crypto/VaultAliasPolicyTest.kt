package xyz.frentzel.caret.core.crypto

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The alias-selection rules, as a plain JVM test with no Keystore involved. */
class VaultAliasPolicyTest {

    @Test
    fun `new non-biometric credential gets the default alias`() {
        assertEquals(
            VaultCrypto.ALIAS_DEFAULT,
            VaultAliasPolicy.aliasForNewCredential(requireBiometric = false)
        )
    }

    @Test
    fun `new biometric credential gets the windowed alias`() {
        assertEquals(
            VaultCrypto.ALIAS_BIOMETRIC_WINDOWED,
            VaultAliasPolicy.aliasForNewCredential(requireBiometric = true)
        )
    }

    @Test
    fun `default alias is not biometric`() {
        assertFalse(VaultAliasPolicy.isBiometricAlias(VaultCrypto.ALIAS_DEFAULT))
    }

    @Test
    fun `windowed biometric alias is biometric`() {
        assertTrue(VaultAliasPolicy.isBiometricAlias(VaultCrypto.ALIAS_BIOMETRIC_WINDOWED))
    }

    @Test
    fun `null alias (keyboard-interactive marker rows) is not biometric`() {
        assertFalse(VaultAliasPolicy.isBiometricAlias(null))
    }

    @Test
    fun `an unrecognised alias string is not biometric`() {
        assertFalse(VaultAliasPolicy.isBiometricAlias("vault_biometric"))
    }

    @Test
    fun `aliases handed out for new credentials agree with the predicate`() {
        assertTrue(VaultAliasPolicy.isBiometricAlias(VaultAliasPolicy.aliasForNewCredential(true)))
        assertFalse(VaultAliasPolicy.isBiometricAlias(VaultAliasPolicy.aliasForNewCredential(false)))
    }
}
