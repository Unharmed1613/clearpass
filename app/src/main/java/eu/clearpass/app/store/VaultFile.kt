package eu.clearpass.app.store

import java.io.IOException

/** The vault file in the cloud folder. Any failure to reach it must surface as an [IOException]. */
interface VaultFile {
    suspend fun read(): ByteArray

    /** Replaces the whole content. */
    suspend fun write(bytes: ByteArray)
}
