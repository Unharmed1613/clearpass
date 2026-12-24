package eu.clearpass.app.store

import java.io.IOException

/** The vault file in the cloud folder. Any failure to reach it must surface as an [IOException]. */
interface VaultFile {
    /** After a failed call: clearpass may no longer use the file, so trying again will not help. */
    val accessLost: Boolean get() = false

    suspend fun read(): ByteArray

    /** Replaces the whole content. */
    suspend fun write(bytes: ByteArray)
}
