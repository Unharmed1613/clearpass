package eu.clearpass.app.vault

import app.keemobile.kotpass.database.KeePassDatabase
import app.keemobile.kotpass.database.header.KdfParameters
import app.keemobile.kotpass.database.measureKeyTransformMillis
import java.security.SecureRandom
import okio.ByteString.Companion.toByteString

/** How much work it takes to unlock a vault. More work protects a weak master password better, but takes longer. */
object KdfTuning {
    const val TARGET_MILLIS = 1000L
    const val SLOW_MILLIS = 3000L
    const val MEMORY_BYTES = 64L * 1024 * 1024
    const val MIN_ROUNDS = 3L
    private const val MOST_AES_ROUNDS = 300_000_000uL

    /** Memory times iterations. */
    private const val MOST_ARGON2_BYTES = 68_719_476_736uL // 1024 times 64 MB
    private const val PARALLELISM = 2
    private const val SALT_BYTES = 32
    private const val ARGON2_VERSION = 0x13u

    fun newParameters(rounds: Long) = KdfParameters.Argon2(
        variant = KdfParameters.Argon2.Variant.Argon2id,
        salt = ByteArray(SALT_BYTES).also(SecureRandom()::nextBytes).toByteString(),
        parallelism = PARALLELISM.toUInt(), memory = MEMORY_BYTES.toULong(), iterations = rounds.coerceAtLeast(MIN_ROUNDS).toULong(),
        version = ARGON2_VERSION, secretKey = null, associatedData = null,
    )

    /** Scales a measurement to about [TARGET_MILLIS]. */
    fun roundsFor(measuredMillis: Long, measuredRounds: Long): Long =
        (measuredRounds * TARGET_MILLIS / measuredMillis.coerceAtLeast(1)).coerceAtLeast(MIN_ROUNDS)

    /** Milliseconds this device needs for [MIN_ROUNDS]. The first run only warms up. */
    fun measure(): Long {
        val db = VaultCodec.create("", VaultCodec.credentials(""), newParameters(MIN_ROUNDS)).db
        db.measureKeyTransformMillis()
        return db.measureKeyTransformMillis()
    }

    /** Far more than any program sets by itself, and minutes on a phone. Dividing, because the product can be too large to hold. */
    fun isAbsurd(work: KdfParameters): Boolean = when (work) {
        is KdfParameters.Aes -> work.rounds > MOST_AES_ROUNDS
        is KdfParameters.Argon2 -> work.iterations > MOST_ARGON2_BYTES / work.memory.coerceAtLeast(1u)
    }

    /** Whether to offer a faster setting. Vaults with the older AES method are left alone. */
    fun isSlow(vault: Vault, unlockMillis: Long): Boolean = vault.argon2 != null && unlockMillis > SLOW_MILLIS
}

/** Milliseconds this device needs to calculate the key of this vault. Reads no file. */
fun Vault.measureUnlock(): Long = db.measureKeyTransformMillis()

/** Sets the work for unlocking to [rounds], but never raises it. */
fun Vault.withFasterUnlock(rounds: Long): Vault {
    val current = argon2 ?: return this
    val new = KdfTuning.newParameters(rounds)
    if (new.memory * new.iterations >= current.memory * current.iterations) return this
    val db = db as KeePassDatabase.Ver4x
    return with(db.copy(header = db.header.copy(kdfParameters = new)))
}

private val Vault.argon2 get() = (db as? KeePassDatabase.Ver4x)?.header?.kdfParameters as? KdfParameters.Argon2
