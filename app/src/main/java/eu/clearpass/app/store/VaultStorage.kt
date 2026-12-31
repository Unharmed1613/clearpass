package eu.clearpass.app.store

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.time.Instant
import java.time.temporal.ChronoUnit

data class BackupCopy(val file: File, val savedAt: Instant)

/**
 * What clearpass keeps in the app's own folder. All of it is encrypted vault files.
 * Writing either succeeds completely or leaves the old file as it was; failures surface as [IOException].
 */
class VaultStorage(private val dir: File, private val maxBackups: Int = 10) {
    private val baseFile = File(dir, "base.kdbx")
    private val pendingFile = File(dir, "pending.kdbx")
    private val backupDir = File(dir, "backups")

    /** The last state shared with the cloud folder. */
    var base: ByteArray?
        get() = read(baseFile)
        set(value) = write(baseFile, value)

    /** Saved by the user, but not confirmed in the cloud folder yet. */
    var pending: ByteArray?
        get() = read(pendingFile)
        set(value) = write(pendingFile, value)

    /** The newest state on the device, whether or not it has reached the file. */
    val latest: ByteArray? get() = pending ?: base

    /** Keeps a copy, unless it is the same as the newest one. Drops the oldest copies once the new one is safe. */
    fun addBackup(bytes: ByteArray, now: Instant) {
        val existing = copies()
        if (existing.firstOrNull()?.copy?.file?.readBytes()?.contentEquals(bytes) == true) return
        val second = now.truncatedTo(ChronoUnit.SECONDS)
        val number = (existing.filter { it.copy.savedAt == second }.maxOfOrNull { it.number } ?: 0) + 1
        val name = second.toString().replace(':', '-') + (if (number > 1) "-$number" else "") + EXTENSION
        val file = File(backupDir, name)
        write(file, bytes)
        copies().filter { it.copy.file != file }.drop(maxBackups - 1).forEach { it.copy.file.delete() }
    }

    /** Newest first. */
    fun backups(): List<BackupCopy> = copies().map { it.copy }

    private class NumberedCopy(val copy: BackupCopy, val number: Int)

    private fun copies(): List<NumberedCopy> = backupDir.listFiles().orEmpty().mapNotNull { file ->
        val (day, hour, minute, second, number) = NAME.matchEntire(file.name)?.destructured ?: return@mapNotNull null
        NumberedCopy(BackupCopy(file, Instant.parse("${day}T$hour:$minute:${second}Z")), number.toIntOrNull() ?: 1)
    }.sortedWith(compareByDescending<NumberedCopy> { it.copy.savedAt }.thenByDescending { it.number })

    private fun read(file: File): ByteArray? = if (file.exists()) file.readBytes() else null

    private fun write(file: File, bytes: ByteArray?) {
        if (bytes == null) {
            Files.deleteIfExists(file.toPath())
            return
        }
        val folder = checkNotNull(file.parentFile)
        if (!folder.isDirectory && !folder.mkdirs()) throw IOException("Cannot create the folder")
        val temp = File(folder, file.name + ".tmp")
        FileOutputStream(temp).use {
            it.write(bytes)
            it.fd.sync()
        }
        Files.move(temp.toPath(), file.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
    }

    private companion object {
        const val EXTENSION = ".kdbx"
        val NAME = Regex("""(\d{4}-\d\d-\d\d)T(\d\d)-(\d\d)-(\d\d)Z(?:-(\d+))?\.kdbx""")
    }
}
