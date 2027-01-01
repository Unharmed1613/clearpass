package eu.clearpass.app.cloud

import java.io.File
import java.io.IOException
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CloudBackupTest {
    @get:Rule val folder = TemporaryFolder()
    private val dropbox = FakeDropbox()
    private val google = FakeGoogle()
    private var now = Instant.parse("2026-12-31T12:00:00Z")
    private val clock = object : Clock() {
        override fun getZone() = ZoneOffset.UTC
        override fun withZone(zone: java.time.ZoneId) = this
        override fun instant() = now
    }
    private var vault: CurrentVault? = CurrentVault("00aa11bb", byteArrayOf(1, 2, 3))
    private var unreadable = false
    private var scheduled = 0
    private val config = CloudConfig(dropboxAppKey = "key", googleRegistered = true)
    private val file by lazy { File(folder.root, "links") }
    private lateinit var store: LinkStore
    private lateinit var cloud: CloudBackup

    @Before fun start() {
        store = LinkStore(file, FakeSealer)
        val oauth = OAuth(config, "eu.test", dropbox, clock::millis)
        cloud = CloudBackup(config, store, oauth, google, dropbox, { if (unreadable) throw IOException() else vault }, clock, { scheduled++ }, { scheduled = 0 })
    }

    private val link get() = cloud.links.value.single { it.service == CloudService.DROPBOX }

    private suspend fun beginSignIn() = cloud.signInPage(CloudService.DROPBOX).substringAfter("&state=").substringBefore("&")

    private suspend fun connect() {
        cloud.finishSignIn("eu.test://oauth/dropbox?code=c&state=${beginSignIn()}")
        cloud.messageShown()
    }

    private fun change(content: Int) { vault = CurrentVault("00aa11bb", byteArrayOf(content.toByte())) }
    private suspend fun save() = cloud.save()[CloudService.DROPBOX]

    @Test fun signingInConnectsAndIsRemembered() = runBlocking {
        connect()
        assertEquals(1, scheduled)
        start() // As after a restart of the app.
        assertEquals("r", link.refreshToken)
        assertFalse("DROPBOX" in file.readText())
    }

    @Test fun strangersAnswersCountForNothing() = runBlocking {
        val state = beginSignIn()
        for (answer in listOf("eu.test://oauth/dropbox?code=c&state=wrong", "eu.test://oauth/dropbox?code=c", "eu.test://oauth/dropbox", "eu.test://oauth/ x")) assertFalse(answer, cloud.finishSignIn(answer))
        assertNull(cloud.message.value)
        cloud.finishSignIn("eu.test://oauth/dropbox?error=access_denied&state=$state")
        assertEquals(CloudMessage.NOT_CONNECTED, cloud.message.value)
        // Used up.
        cloud.finishSignIn("eu.test://oauth/dropbox?code=c&state=$state")
        assertTrue(cloud.links.value.isEmpty())
    }

    @Test fun anAnswerForAnotherServiceIsRefused() = runBlocking {
        cloud.finishSignIn("eu.test://oauth/koofr?code=c&state=${beginSignIn()}")
        assertEquals(CloudMessage.NOT_CONNECTED, cloud.message.value)
        assertTrue(cloud.links.value.isEmpty())
    }

    @Test fun aBackupIsSavedAndComesBack() = runBlocking {
        connect()
        assertEquals(SaveResult.SAVED, save())
        assertEquals(setOf("clearpass-backup-2026-12-31T12-00-00Z-00aa11bb.kdbx"), dropbox.files.keys)
        assertEquals(now.toEpochMilli(), link.savedAt)
        val found = cloud.backups(CloudService.DROPBOX)!!.single()
        assertEquals(now, found.savedAt)
        assertArrayEquals(vault!!.bytes, cloud.read(CloudService.DROPBOX, found))
    }

    @Test fun withoutAChangeNothingIsSent() = runBlocking {
        connect()
        save()
        assertEquals(SaveResult.UNCHANGED, save())
        assertEquals(1, dropbox.uploads)
        change(2)
        assertEquals(SaveResult.SAVED, save())
        assertEquals(SaveResult.SAVED, cloud.save(only = CloudService.DROPBOX)[CloudService.DROPBOX])
        assertEquals(3, dropbox.uploads)
    }

    @Test fun withoutAVaultNothingIsSent() = runBlocking {
        connect()
        vault = null
        assertTrue(cloud.save().isEmpty())
        assertEquals(0, dropbox.uploads)
    }

    @Test fun tenAreKeptAndOtherFilesLeftAlone() = runBlocking {
        val others = listOf("clearpass-backup-2020-01-01T00-00-00Z-ffffffff.kdbx", "notes.txt")
        others.forEach { dropbox.files[it] = byteArrayOf(0) }
        connect()
        repeat(12) {
            now += Duration.ofHours(1)
            change(it)
            assertEquals(SaveResult.SAVED, save())
        }
        assertEquals(12, dropbox.files.size)
        assertTrue(dropbox.files.keys.containsAll(others))
        assertEquals(now, cloud.backups(CloudService.DROPBOX)!!.first().savedAt)
    }

    /** The date of the device was ahead for a while. */
    @Test fun theNewBackupStaysEvenIfItsDateIsTheOldest() = runBlocking {
        connect()
        repeat(10) { now += Duration.ofHours(1); change(it); save() }
        now -= Duration.ofDays(400)
        change(99)
        assertEquals(SaveResult.SAVED, save())
        assertEquals(10, dropbox.files.size)
        assertArrayEquals(byteArrayOf(99), cloud.backups(CloudService.DROPBOX)!!.single { it.savedAt == now }.let { cloud.read(CloudService.DROPBOX, it) })
    }

    @Test fun anUnreadableVaultIsAFailedBackup() = runBlocking {
        connect()
        unreadable = true
        assertEquals(SaveResult.FAILED, save())
        assertEquals(CloudProblem.NO_ANSWER, link.problem)
    }

    @Test fun anotherVaultNeedsANewConnection() = runBlocking {
        connect()
        save()
        cloud.disconnectAll()
        assertTrue(cloud.links.value.isEmpty())
        assertEquals(0, scheduled)
        assertEquals(1, dropbox.files.size)
    }

    @Test fun aCutOffUploadDeletesNothingAndIsNotCalledSaved() = runBlocking {
        connect()
        repeat(10) { now += Duration.ofHours(1); change(it); save() }
        val before = dropbox.files.keys.toSet()
        val savedAt = link.savedAt
        dropbox.cutsOff = true
        now += Duration.ofHours(1)
        change(99)
        assertEquals(SaveResult.FAILED, save())
        assertTrue(dropbox.files.keys.containsAll(before))
        assertEquals(savedAt, link.savedAt)
        assertEquals(CloudProblem.NO_ANSWER, link.problem)
    }

    @Test fun aFailureIsShownUntilItWorksAgain() = runBlocking {
        connect()
        save()
        val savedAt = link.savedAt
        dropbox.offline = true
        change(2)
        assertEquals(SaveResult.FAILED, save())
        assertEquals(CloudProblem.NO_ANSWER, link.problem)
        assertEquals(savedAt, link.savedAt)
        assertNull(cloud.backups(CloudService.DROPBOX))
        dropbox.offline = false
        dropbox.full = true
        assertEquals(SaveResult.FULL, save())
        assertEquals(CloudProblem.STORAGE_FULL, link.problem)
        dropbox.full = false
        assertEquals(SaveResult.SAVED, save())
        assertNull(link.problem)
    }

    @Test fun aWithdrawnGrantAsksToSignInAgain() = runBlocking {
        connect()
        dropbox.signedOut = true
        assertEquals(SaveResult.SIGN_IN_AGAIN, save())
        val before = scheduled
        cloud.changed()
        assertEquals(before, scheduled)
        dropbox.signedOut = false
        connect()
        assertEquals(SaveResult.SAVED, save())
    }

    @Test fun oneServiceDoesNotHoldUpTheOther() = runBlocking {
        connect()
        cloud.finishGoogle("g")
        assertEquals(listOf(CloudService.GOOGLE_DRIVE, CloudService.DROPBOX), cloud.links.value.map { it.service })
        assertEquals("ich@example.org", cloud.links.value.first().account)
        google.signedOut = true
        assertEquals(mapOf(CloudService.GOOGLE_DRIVE to SaveResult.SIGN_IN_AGAIN, CloudService.DROPBOX to SaveResult.SAVED), cloud.save())
        assertNull(link.problem)
        assertNotNull(link.savedAt)
    }

    @Test fun disconnectingLeavesTheBackups() = runBlocking {
        connect()
        save()
        cloud.disconnect(CloudService.DROPBOX)
        assertTrue(cloud.links.value.isEmpty())
        assertTrue(cloud.save().isEmpty())
        cloud.changed()
        assertEquals(0, scheduled)
        assertEquals(1, dropbox.files.size)
        start()
        assertTrue(cloud.links.value.isEmpty())
    }

    @Test fun damagedLinksStartOver() {
        file.writeBytes(ByteArray(100) { 7 })
        assertTrue(LinkStore(file, FakeSealer).links.value.isEmpty())
    }

    @Test fun tokensStayOutOfMessages() {
        assertFalse("geheim" in CloudLink(CloudService.KOOFR, accessToken = "geheim", refreshToken = "geheim").toString())
    }

    @Test fun backupsAreFoundByTheirNames() {
        val name = backupName(now, vaultId("eins"))
        val names = listOf(name, "clearpass-backup-2026-13-31T12-00-00Z-00aa11bb.kdbx", "$name.bak", "clearpass.kdbx")
        assertEquals(listOf(name), backupsIn(names.map { CloudFile(it, it) }).map { it.file.name })
    }
}
