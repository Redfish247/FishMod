package fishmod.utils.config

import com.google.gson.JsonParser
import fishmod.utils.SafeFiles
import fishmod.utils.debug.FishDebug
import fishmod.utils.debug.FishDiag
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

object ConfigBackup {

    @JvmStatic
    fun run(path: String) {
        try {
            val file = File(path)
            if (!file.isFile) return
            val backup = File("$path.bak")
            if (isValid(file)) {
                SafeFiles.writeAtomic(backup, file.readBytes())
            } else if (backup.isFile && isValid(backup)) {
                Files.copy(file.toPath(), File("$path.corrupt").toPath(), StandardCopyOption.REPLACE_EXISTING)
                SafeFiles.writeAtomic(file, backup.readBytes())
                FishDebug.LOGGER.warn("[ConfigBackup] {} was corrupt, restored from backup", path)
            } else {
                FishDebug.LOGGER.warn("[ConfigBackup] {} is corrupt and has no usable backup", path)
            }
        } catch (e: Exception) {
            FishDiag.fail("ConfigBackup.1", "config backup failed for $path", e)
        }
    }

    private fun isValid(file: File): Boolean = try {
        JsonParser.parseString(file.readText(Charsets.UTF_8)).isJsonObject
    } catch (_: Exception) {
        false
    }
}
