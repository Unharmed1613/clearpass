package eu.clearpass.app.vault

import app.keemobile.kotpass.database.KeePassDatabase
import app.keemobile.kotpass.database.header.KdfParameters
import eu.clearpass.app.TestVaults
import eu.clearpass.app.dump
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class KdfTuningTest {
    private val Vault.kdf get() = (db as KeePassDatabase.Ver4x).header.kdfParameters as KdfParameters.Argon2

    private fun Vault.withRounds(rounds: Int): Vault {
        val db = db as KeePassDatabase.Ver4x
        return with(db.copy(header = db.header.copy(kdfParameters = KdfTuning.newParameters(3).copy(iterations = rounds.toULong()))))
    }

    @Test fun scalesRounds() {
        assertEquals(10, KdfTuning.roundsFor(300, 3))
        assertEquals(20, KdfTuning.roundsFor(2000, 40))
    }

    @Test fun neverBelowMinimum() {
        assertEquals(3, KdfTuning.roundsFor(5000, 3))
        assertTrue(KdfTuning.roundsFor(0, 3) >= 3)
        assertEquals(3uL, KdfTuning.newParameters(1).iterations)
    }

    @Test fun newParametersAreStrongAndFresh() {
        val kdf = KdfTuning.newParameters(5)
        assertEquals(KdfParameters.Argon2.Variant.Argon2id, kdf.variant)
        assertEquals(64uL * 1024uL * 1024uL, kdf.memory)
        assertEquals(32, kdf.salt.size)
        assertNotEquals(kdf.salt, KdfTuning.newParameters(5).salt)
    }

    @Test fun measuresThisDevice() = assertTrue(KdfTuning.measure() > 0)

    @Test fun fasterUnlockKeepsPasswordAndContent() {
        val slow = TestVaults.open("keepassxc").withRounds(40)
        val fast = slow.withFasterUnlock(3)
        assertEquals(3uL, fast.kdf.iterations)
        assertEquals(slow.dump(), TestVaults.reopen(fast).dump())
    }

    @Test fun fasterUnlockNeverRaisesCost() {
        val vault = TestVaults.empty().withRounds(2)
        assertSame(vault, vault.withFasterUnlock(3))
        assertSame(vault, vault.withFasterUnlock(50))
    }

    @Test fun onlySlowVaultsAreOffered() {
        val vault = TestVaults.empty()
        assertTrue(KdfTuning.isSlow(vault, 3001))
        assertFalse(KdfTuning.isSlow(vault, 3000))
    }

    @Test fun aesVaultIsNeverOffered() {
        val vault = TestVaults.open("v3")
        assertFalse(KdfTuning.isSlow(vault, 60_000))
        assertSame(vault, vault.withFasterUnlock(3))
    }

    @Test fun measuringGrowsWithTheWork() {
        fun vault(rounds: Long) = VaultCodec.create("", VaultCodec.credentials("x"), KdfTuning.newParameters(rounds))
        vault(3).measureUnlock()
        val little = vault(3).measureUnlock()
        assertTrue(little > 0)
        assertTrue(vault(30).measureUnlock() > little * 2)
    }
}
