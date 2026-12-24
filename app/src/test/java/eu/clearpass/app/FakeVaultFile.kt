package eu.clearpass.app

import eu.clearpass.app.store.VaultFile
import java.io.IOException

/** A file in a cloud folder that can fail in every way a test needs. */
class FakeVaultFile(@Volatile var content: ByteArray = ByteArray(0)) : VaultFile {
    @Volatile override var accessLost = false
    @Volatile var offline = false
    @Volatile var writes = 0

    /** Runs before each read and gets the number of the read. */
    var beforeRead: (Int) -> Unit = {}
    var reads = 0

    /** Runs before each write. Can wait, so that a test can do something meanwhile. */
    var beforeWrite: suspend () -> Unit = {}

    /** How much of a write arrives. */
    var arriving: (ByteArray) -> ByteArray = { it }

    override suspend fun read(): ByteArray {
        beforeRead(++reads)
        if (offline) throw IOException("offline")
        return content
    }

    override suspend fun write(bytes: ByteArray) {
        beforeWrite()
        if (offline) throw IOException("offline")
        writes++
        content = arriving(bytes)
    }
}
