package fishmod.utils

import org.slf4j.LoggerFactory
import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

object SafeFiles {
    private val LOGGER = LoggerFactory.getLogger("fishmod")

    @JvmStatic
    fun quarantine(file: Path, error: Throwable) {
        val backup = file.resolveSibling(file.fileName.toString() + ".bak")
        LOGGER.error("Failed to load {}, moving it to {} and starting empty", file, backup.fileName, error)
        try {
            Files.move(file, backup, StandardCopyOption.REPLACE_EXISTING)
        } catch (e: Exception) {
            LOGGER.error("Could not back up {}", file, e)
        }
    }

    @JvmStatic
    fun quarantine(file: File, error: Throwable) = quarantine(file.toPath(), error)

    @JvmStatic
    fun writeAtomic(file: Path, text: String) = writeAtomic(file, text.toByteArray(StandardCharsets.UTF_8))

    @JvmStatic
    fun writeAtomic(file: Path, bytes: ByteArray) {
        file.toAbsolutePath().parent?.let { Files.createDirectories(it) }
        val tmp = file.resolveSibling(file.fileName.toString() + ".tmp")
        try {
            Files.write(tmp, bytes)
            try {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } catch (e: java.nio.file.AtomicMoveNotSupportedException) {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            Files.deleteIfExists(tmp)
        }
    }

    @JvmStatic
    fun writeAtomic(file: File, text: String) = writeAtomic(file.toPath(), text)

    @JvmStatic
    fun writeAtomic(file: File, bytes: ByteArray) = writeAtomic(file.toPath(), bytes)
}
