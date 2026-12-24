package eu.clearpass.app.store

import android.content.ContentProvider
import android.content.ContentResolver
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

/** Stands in for a cloud app. Runs in the same process, so that a test can make it fail or hang. */
private class FakeProvider(val file: File) : ContentProvider() {
    var failWith: (() -> Exception)? = null
    var returnsNothing = false
    var hangs = false
    var known = true
    var refusedModes = emptySet<String>()
    val modes = mutableListOf<String>()

    override fun openFile(uri: Uri, mode: String, signal: CancellationSignal?): ParcelFileDescriptor? {
        modes += mode
        if (hangs) Thread.sleep(5_000)
        failWith?.let { throw it() }
        if (mode in refusedModes) throw IllegalArgumentException("mode")
        return if (returnsNothing) null else ParcelFileDescriptor.open(file, ParcelFileDescriptor.parseMode(mode))
    }

    override fun query(uri: Uri, projection: Array<String>?, selection: String?, args: Array<String>?, order: String?): Cursor =
        MatrixCursor(arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID)).apply { if (known) addRow(arrayOf("1")) }

    override fun onCreate() = true
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, args: Array<String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<String>?) = 0
}

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 29) // ContentResolver.wrap
class SafVaultFileTest {
    @get:Rule val folder = TemporaryFolder()

    private val uri = Uri.parse("content://eu.clearpass.test/document/1")
    private val provider by lazy { FakeProvider(folder.newFile()) }
    private var granted = true

    private fun file(timeoutMillis: Long = 30_000) = SafVaultFile(ContentResolver.wrap(provider), uri, timeoutMillis) { granted }

    private fun SafVaultFile.readFails(): IOException = assertThrows(IOException::class.java) { runBlocking { read() } }

    @Test fun readsAndWrites() = runBlocking {
        val bytes = ByteArray(300_000) { it.toByte() }
        file().write(bytes)
        assertArrayEquals(bytes, provider.file.readBytes())
        assertArrayEquals(bytes, file().read())
    }

    @Test fun shorterContentReplacesLongerOne() = runBlocking {
        file().write(ByteArray(1000) { 1 })
        file().write(ByteArray(10) { 2 })
        assertArrayEquals(ByteArray(10) { 2 }, file().read())
    }

    @Test fun writesWhereReadingAndWritingAtOnceIsRefused() = runBlocking {
        provider.refusedModes = setOf("rwt")
        file().write(byteArrayOf(1, 2))
        assertEquals(listOf("rwt", "wt"), provider.modes)
        assertArrayEquals(byteArrayOf(1, 2), provider.file.readBytes())
    }

    @Test fun everyProviderErrorIsIOException() {
        val errors = listOf<() -> Exception>(
            { SecurityException() }, { FileNotFoundException() }, { IllegalStateException() }, { IllegalArgumentException() }, { NullPointerException() },
        )
        for (error in errors) {
            provider.failWith = error
            file().readFails()
            assertThrows(IOException::class.java) { runBlocking { file().write(byteArrayOf(1)) } }
        }
        provider.failWith = null
        provider.returnsNothing = true
        file().readFails()
        assertThrows(IOException::class.java) { runBlocking { file().write(byteArrayOf(1)) } }
    }

    @Test fun revokedPermissionIsAccessLost() {
        fun lostAfter(error: () -> Exception): Boolean {
            provider.failWith = error
            return file().also { it.readFails() }.accessLost
        }
        assertTrue(lostAfter { SecurityException() })
        assertFalse(lostAfter { IOException() })
        granted = false
        assertTrue(lostAfter { IOException() })
    }

    /** Cloud apps report "not found" while offline, too. */
    @Test fun missingFileIsAccessLostOnlyIfTheProviderNoLongerKnowsIt() {
        provider.failWith = { FileNotFoundException() }
        assertFalse(file().also { it.readFails() }.accessLost)
        provider.known = false
        assertTrue(file().also { it.readFails() }.accessLost)
    }

    @Test fun accessLostResetsAfterSuccess() = runBlocking {
        val file = file()
        provider.failWith = { SecurityException() }
        file.readFails()
        provider.failWith = null
        file.read()
        assertFalse(file.accessLost)
    }

    @Test fun hangingProviderTimesOut() {
        provider.hangs = true
        val start = System.nanoTime()
        file(timeoutMillis = 500).readFails()
        assertTrue(System.nanoTime() - start < 2_000_000_000)
    }

    /** A write that was given up must not hit the file later, when something newer may be in it. */
    @Test fun writeThatTimedOutNeverArrives() {
        provider.file.writeBytes(byteArrayOf(7))
        provider.hangs = true
        provider.refusedModes = setOf("rwt")
        assertThrows(IOException::class.java) { runBlocking { file(timeoutMillis = 300).write(byteArrayOf(1)) } }
        Thread.sleep(6_000)
        assertArrayEquals(byteArrayOf(7), provider.file.readBytes())
    }
}
