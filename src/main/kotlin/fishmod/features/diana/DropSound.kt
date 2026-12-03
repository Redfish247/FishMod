package fishmod.features.diana

import fishmod.utils.config.values.FishSettings
import fishmod.utils.debug.FishDiag
import net.fabricmc.loader.api.FabricLoader
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.FloatControl

object DropSound {

    const val NONE = "No sound"

    val folder: Path = FabricLoader.getInstance().configDir.resolve("FishMod").resolve("dropsounds")

    fun names(): List<String> {
        val files = try {
            Files.createDirectories(folder)
            Files.list(folder).use { s ->
                s.map { it.fileName.toString() }.filter { it.lowercase(Locale.ROOT).endsWith(".wav") }.sorted().toList()
            }
        } catch (e: Exception) {
            FishDiag.fail("DropSound.1", "drop sound folder list failed at $folder", e)
            emptyList()
        }
        return listOf(NONE) + files
    }

    fun play() {
        val name = DianaSettings.dianaDropSound
        if (name == NONE || name.isBlank()) return
        val file = folder.resolve(name).normalize()
        if (!file.startsWith(folder) || !Files.isRegularFile(file)) return
        val vol = FishSettings.soundMasterVolume.coerceIn(0, 100) / 100f
        Thread({
            try {
                AudioSystem.getAudioInputStream(file.toFile()).use { ais ->
                    val clip = AudioSystem.getClip()
                    clip.open(ais)
                    if (clip.isControlSupported(FloatControl.Type.MASTER_GAIN)) {
                        val gain = clip.getControl(FloatControl.Type.MASTER_GAIN) as FloatControl
                        val db = if (vol <= 0.0001f) gain.minimum else (20.0 * Math.log10(vol.toDouble())).toFloat()
                        gain.value = db.coerceIn(gain.minimum, gain.maximum)
                    }
                    clip.addLineListener { if (it.type == javax.sound.sampled.LineEvent.Type.STOP) clip.close() }
                    clip.start()
                    Thread.sleep(clip.microsecondLength / 1000 + 200)
                }
            } catch (e: Exception) {
                FishDiag.fail("DropSound.2", "drop sound play failed for $name", e)
            }
        }, "FishMod-DropSound").apply { isDaemon = true }.start()
    }
}
