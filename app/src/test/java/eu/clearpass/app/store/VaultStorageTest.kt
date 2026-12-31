package eu.clearpass.app.store

import java.io.File
import java.time.Instant
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class VaultStorageTest {
    @get:Rule val folder = TemporaryFolder()
    private val dir get() = File(folder.root, "vault")
    private val storage by lazy { VaultStorage(dir) }
    private val t = Instant.parse("2026-12-23T18:04:05.678Z")

    private fun contents() = storage.backups().map { it.file.readBytes().single().toInt() }

    @Test fun keepsStatesAcrossRestarts() {
        assertNull(storage.base)
        storage.base = byteArrayOf(1)
        storage.pending = byteArrayOf(2)
        val again = VaultStorage(dir)
        assertArrayEquals(byteArrayOf(1), again.base)
        assertArrayEquals(byteArrayOf(2), again.pending)
        again.pending = null
        assertNull(VaultStorage(dir).pending)
    }

    @Test fun latestIsWhatWasSavedLast() {
        assertNull(storage.latest)
        storage.base = byteArrayOf(1)
        assertArrayEquals(byteArrayOf(1), storage.latest)
        storage.pending = byteArrayOf(2)
        assertArrayEquals(byteArrayOf(2), storage.latest)
    }

    @Test fun keepsTenNewestBackups() {
        for (i in 1..12) storage.addBackup(byteArrayOf(i.toByte()), t.plusSeconds(i.toLong()))
        assertEquals((12 downTo 3).toList(), contents())
        assertEquals(Instant.parse("2026-12-23T18:04:17Z"), storage.backups().first().savedAt)
        assertEquals("2026-12-23T18-04-17Z.kdbx", storage.backups().first().file.name)
    }

    @Test fun sameContentIsNotBackedUpTwiceInARow() {
        for ((i, content) in listOf(1, 1, 2, 1).withIndex()) storage.addBackup(byteArrayOf(content.toByte()), t.plusSeconds(i.toLong()))
        assertEquals(listOf(1, 2, 1), contents())
    }

    @Test fun twoBackupsInOneSecondBothStay() {
        for (i in 1..12) storage.addBackup(byteArrayOf(i.toByte()), t)
        assertEquals((12 downTo 3).toList(), contents())
    }

    /** After the clock was set back, the newest copy looks like the oldest. */
    @Test fun newBackupIsNeverTheOneThatGoes() {
        for (i in 1..10) storage.addBackup(byteArrayOf(i.toByte()), t.plusSeconds(i.toLong()))
        storage.addBackup(byteArrayOf(99), t.minusSeconds(3600))
        assertTrue(99 in contents())
        assertEquals(10, contents().size)
    }

    @Test fun foreignFilesAreLeftAlone() {
        storage.addBackup(byteArrayOf(1), t)
        val foreign = File(dir, "backups/notes.txt").apply { writeText("x") }
        for (i in 2..15) storage.addBackup(byteArrayOf(i.toByte()), t.plusSeconds(i.toLong()))
        assertTrue(foreign.exists())
        assertEquals(10, contents().size)
    }

    @Test fun leftoverTempFileIsIgnored() {
        dir.mkdirs()
        File(dir, "pending.kdbx.tmp").writeBytes(byteArrayOf(1))
        assertNull(storage.pending)
        storage.pending = byteArrayOf(2)
        assertArrayEquals(byteArrayOf(2), storage.pending)
    }

    @Test fun failedWriteKeepsOldFile() {
        storage.pending = byteArrayOf(1)
        File(dir, "pending.kdbx.tmp").mkdir() // Makes writing the temporary file fail.
        assertThrows(java.io.IOException::class.java) { storage.pending = byteArrayOf(2) }
        assertArrayEquals(byteArrayOf(1), storage.pending)
    }
}
