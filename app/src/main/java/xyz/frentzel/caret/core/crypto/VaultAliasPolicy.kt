package xyz.frentzel.caret.core.crypto

/**
 * Alias-selection rules, split out of [CredentialVault] so they have a plain JVM test and not only an
 * instrumented one against a real Keystore. See VaultCrypto for what the two aliases are.
 */
object VaultAliasPolicy {
    fun aliasForNewCredential(requireBiometric: Boolean): String =
        if (requireBiometric) VaultCrypto.ALIAS_BIOMETRIC_WINDOWED else VaultCrypto.ALIAS_DEFAULT

    /** `null` is a keyboard-interactive marker row, which has no alias. */
    fun isBiometricAlias(alias: String?): Boolean = alias == VaultCrypto.ALIAS_BIOMETRIC_WINDOWED
}
