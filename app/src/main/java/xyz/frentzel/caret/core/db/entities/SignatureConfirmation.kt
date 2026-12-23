package xyz.frentzel.caret.core.db.entities

/**
 * How a Key asks before it signs: never, every time, or once per destination for a period (see
 * `SignatureGate.approve`). Stored as `confirm_each_signature` and `signature_period_seconds`.
 */
enum class SignatureConfirmation(val label: String, val confirms: Boolean, val periodSeconds: Int) {
    NEVER("Never", false, 0),
    EVERY_TIME("Every time", true, 0),
    ONE_MINUTE("Once per host for 1 minute", true, 60),
    FIVE_MINUTES("Once per host for 5 minutes", true, 300),
    FIFTEEN_MINUTES("Once per host for 15 minutes", true, 900),
    ONE_HOUR("Once per host for 1 hour", true, 3600),
    ;

    /** Fewer prompts than [other]: switching to it needs the fingerprint, like turning it off. */
    fun isLooserThan(other: SignatureConfirmation): Boolean = strictness < other.strictness

    private val strictness: Int get() = when {
        !confirms -> 0
        periodSeconds == 0 -> Int.MAX_VALUE
        else -> Int.MAX_VALUE - periodSeconds
    }

    companion object {
        /** The values the schema's CHECK allows. */
        val PERIODS: List<Int> = entries.map { it.periodSeconds }.distinct()

        fun of(confirms: Boolean, periodSeconds: Int): SignatureConfirmation =
            if (!confirms) NEVER else entries.firstOrNull { it.confirms && it.periodSeconds == periodSeconds } ?: EVERY_TIME
    }
}

val CredentialEntity.signatureConfirmation: SignatureConfirmation
    get() = SignatureConfirmation.of(confirmEachSignature, signaturePeriodSeconds)
