package eu.clearpass.app.store

import android.Manifest
import android.content.ContentResolver
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.DocumentsProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.time.Instant
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

private const val AUTHORITY = "eu.clearpass.test.folder"

/** One flat folder, `root`. */
private class FakeFolder(val dir: File) : DocumentsProvider() {
    var writable = true

    private fun rows(files: List<File>): Cursor =
        MatrixCursor(arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME)).apply { files.forEach { addRow(arrayOf(it.name, it.name)) } }

    override fun onCreate() = true
    override fun queryRoots(projection: Array<String>?) = rows(emptyList())
    override fun queryDocument(id: String, projection: Array<String>?) = rows(listOf(File(dir, id)))
    override fun queryChildDocuments(parent: String, projection: Array<String>?, order: String?) = rows(dir.listFiles().orEmpty().toList())
    override fun isChildDocument(parent: String, id: String) = true
    override fun deleteDocument(id: String) { File(dir, id).delete() }
    override fun createDocument(parent: String, mime: String, name: String): String = name.also { File(dir, it).createNewFile() }
    override fun openDocument(id: String, mode: String, signal: CancellationSignal?): ParcelFileDescriptor {
        if (!writable) throw FileNotFoundException()
        return ParcelFileDescriptor.open(File(dir, id), ParcelFileDescriptor.parseMode(mode))
    }
}

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 29)
class BackupFolderTest {
    @get:Rule val temp = TemporaryFolder()

    private val target by lazy { temp.newFolder("target") }
    private val source by lazy { temp.newFolder("source") }
    private val provider by lazy {
        FakeFolder(target).apply {
            val info = ProviderInfo().apply {
                authority = AUTHORITY
                exported = true
                grantUriPermissions = true
                readPermission = Manifest.permission.MANAGE_DOCUMENTS
                writePermission = Manifest.permission.MANAGE_DOCUMENTS
            }
            attachInfo(InstrumentationRegistry.getInstrumentation().targetContext, info)
        }
    }
    private val folder by lazy { BackupFolder(ContentResolver.wrap(provider), DocumentsContract.buildTreeDocumentUri(AUTHORITY, "root")) }

    private val storage by lazy { VaultStorage(source, maxBackups = 20) }
    private val t0 = Instant.parse("2027-01-02T09:00:00Z")

    private fun copies(count: Int): List<BackupCopy> {
        for (i in 1..count) storage.addBackup(byteArrayOf(i.toByte()), t0.plusSeconds(i.toLong()))
        return storage.backups()
    }

    private val names get() = target.list().orEmpty().sorted()

    @Test fun mirrorKeepsTenAndForeignFiles() = runBlocking {
        for (foreign in listOf("urlaub.kdbx", "clearpass-backup-alt.kdbx")) File(target, foreign).writeText("x")
        File(target, "clearpass-backup-2020-01-01T00-00-00Z.kdbx").writeText("x")
        folder.mirror(copies(12))
        val own = names - setOf("urlaub.kdbx", "clearpass-backup-alt.kdbx")
        assertEquals(10, own.size)
        assertEquals("clearpass-backup-2027-01-02T09-00-03Z.kdbx", own.first())
        assertArrayEquals(byteArrayOf(12), File(target, own.last()).readBytes())
        assertEquals(12, names.size)
    }

    /** The date of the device was ahead for a while. */
    @Test fun theNewestStateIsMirroredEvenIfItsDateIsTheOldest() = runBlocking {
        folder.mirror(copies(10))
        storage.addBackup(byteArrayOf(99), t0.minusSeconds(1000))
        folder.mirror(storage.backups())
        assertEquals(10, names.size)
        assertArrayEquals(byteArrayOf(99), File(target, names.first()).readBytes())
    }

    @Test fun mirrorTwiceAddsNothing() = runBlocking {
        val copies = copies(3)
        folder.mirror(copies)
        val before = names.associateWith { File(target, it).lastModified() }
        folder.mirror(copies)
        assertEquals(before, names.associateWith { File(target, it).lastModified() })
    }

    /** Half a copy would look like a good one. */
    @Test fun failedCopyLeavesNothingBehind() {
        provider.writable = false
        assertThrows(IOException::class.java) { runBlocking { folder.mirror(copies(1)) } }
        assertTrue(names.isEmpty())
    }
}
