package fishmod.features.diana

import fishmod.utils.config.values.FishSettings
import fishmod.utils.debug.FishDiag
import net.fabricmc.loader.api.FabricLoader
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioInputStream
import java.io.ByteArrayInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.lwjgl.stb.STBVorbis
import org.lwjgl.system.MemoryStack
import org.lwjgl.system.libc.LibCStdlib
import javax.sound.sampled.FloatControl

object DropSound {

    const val NONE = "No sound"
    const val DEFAULT = "Default"

    val folder: Path = FabricLoader.getInstance().configDir.resolve("FishMod").resolve("dropsounds")

    private fun wavs(): List<String> = try {
        Files.createDirectories(folder)
        Files.list(folder).use { s ->
            s.map { it.fileName.toString() }.filter { isAudio(it) }.sorted().toList()
        }
    } catch (e: Exception) {
        FishDiag.fail("DropSound.1", "drop sound folder list failed at $folder", e)
        emptyList()
    }

    private fun isAudio(n: String): Boolean = n.lowercase(Locale.ROOT).let { it.endsWith(".wav") || it.endsWith(".ogg") }

    private fun stream(file: Path): AudioInputStream {
        if (!file.toString().lowercase(Locale.ROOT).endsWith(".ogg")) return AudioSystem.getAudioInputStream(file.toFile())
        MemoryStack.stackPush().use { st ->
            val ch = st.mallocInt(1)
            val rate = st.mallocInt(1)
            val pcm = STBVorbis.stb_vorbis_decode_filename(file.toString(), ch, rate) ?: throw IllegalStateException("bad ogg")
            try {
                val bytes = ByteArray(pcm.remaining() * 2)
                ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().put(pcm)
                val fmt = AudioFormat(rate[0].toFloat(), 16, ch[0], true, false)
                return AudioInputStream(ByteArrayInputStream(bytes), fmt, (bytes.size / (2 * ch[0])).toLong())
            } finally {
                LibCStdlib.free(pcm)
            }
        }
    }

    fun names(): List<String> = listOf(NONE) + wavs()

    fun namesWithDefault(): List<String> = listOf(DEFAULT) + names()

    private fun overrides(): Map<String, String> =
        DianaSettings.dianaDropSoundByDrop.split('|').mapNotNull { e ->
            val i = e.indexOf('=')
            if (i <= 0) null else e.substring(0, i) to e.substring(i + 1)
        }.toMap()

    fun forDrop(key: String): String = overrides()[key] ?: DEFAULT

    fun setForDrop(key: String, value: String) {
        val m = LinkedHashMap(overrides())
        if (value == DEFAULT) m.remove(key) else m[key] = value
        DianaSettings.dianaDropSoundByDrop = m.entries.joinToString("|") { "${it.key}=${it.value}" }
    }

    fun play(key: String) {
        var name = forDrop(key)
        if (name == DEFAULT) name = DianaSettings.dianaDropSound
        if (name == NONE || name.isBlank()) return
        if (!isAudio(name)) return
        val file = folder.resolve(name).normalize()
        if (!file.startsWith(folder) || !Files.isRegularFile(file)) return
        val vol = FishSettings.soundMasterVolume.coerceIn(0, 100) / 100f * DianaSettings.dianaDropSoundVolume.coerceIn(0, 100) / 100f
        Thread({
            try {
                stream(file).use { ais ->
                    val clip = AudioSystem.getClip()
                    try { clip.open(ais) } catch (e: Exception) { clip.close(); throw e }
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
