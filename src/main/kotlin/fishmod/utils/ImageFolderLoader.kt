package fishmod.utils

import com.mojang.blaze3d.platform.NativeImage
import fishmod.utils.debug.FishDiag
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents
import net.fabricmc.loader.api.FabricLoader
import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.texture.DynamicTexture
import net.minecraft.network.chat.Component
import net.minecraft.resources.Identifier
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardWatchEventKinds
import java.nio.file.WatchService
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

open class ImageFolderLoader(folder: String, private val idPrefix: String, private val tag: String) {

    val NO_IMAGE = "No image"

    private val imagesPath: Path = FabricLoader.getInstance().configDir.resolve("FishMod").resolve(folder)
    private val loaded = ConcurrentHashMap<String, ImageData>()
    private val badWarned = ConcurrentHashMap.newKeySet<String>()
    private val diag = "${tag}ImageLoader"
    private var watchService: WatchService? = null
    private var started = false

    fun getImagesPath(): Path = imagesPath

    fun init() {
        if (started) return
        started = true
        try {
            Files.createDirectories(imagesPath)
            Files.list(imagesPath).use { stream ->
                stream.filter { isPng(it) }.forEach { loadImage(it, quiet = true) }
            }
            val ws = imagesPath.fileSystem.newWatchService()
            watchService = ws
            imagesPath.register(ws, StandardWatchEventKinds.ENTRY_CREATE, StandardWatchEventKinds.ENTRY_MODIFY, StandardWatchEventKinds.ENTRY_DELETE)
            val t = Thread(::watchLoop, "FishMod-$diag")
            t.isDaemon = true
            t.start()
            ClientLifecycleEvents.CLIENT_STOPPING.register { close() }
        } catch (e: Exception) {
            FishDiag.fail("$diag.1", "image folder setup/watch failed at $imagesPath", e)
        }
    }

    fun close() {
        started = false
        try {
            watchService?.close()
        } catch (e: Exception) {
            FishDiag.fail("$diag.2", "closing image watch service failed", e)
        }
        watchService = null
    }

    private fun watchLoop() {
        val ws = watchService ?: return
        while (true) {
            val key = try {
                ws.poll(1L, TimeUnit.SECONDS)
            } catch (e: InterruptedException) {
                return
            } catch (e: java.nio.file.ClosedWatchServiceException) {
                return
            }
            if (key != null) {
                for (event in key.pollEvents()) {
                    if (event.kind() == StandardWatchEventKinds.OVERFLOW) continue
                    val name = event.context() as Path
                    val file = imagesPath.resolve(name)
                    val base = nameWithoutExt(name.fileName.toString())
                    try {
                        if (event.kind() == StandardWatchEventKinds.ENTRY_CREATE || event.kind() == StandardWatchEventKinds.ENTRY_MODIFY) {
                            Thread.sleep(200L)
                            if (Files.exists(file, LinkOption.NOFOLLOW_LINKS) && isPng(file)) loadImage(file)
                        } else if (event.kind() == StandardWatchEventKinds.ENTRY_DELETE && loaded.containsKey(base)) {
                            unloadImage(base)
                        }
                    } catch (e: Exception) {
                        FishDiag.fail("$diag.3", "image watch event failed kind=${event.kind().name()} file=$name", e)
                    }
                }
                key.reset()
            }
        }
    }

    private fun isPng(path: Path) = path.toString().lowercase(Locale.ROOT).endsWith(".png")

    private fun hasPngSignature(path: Path): Boolean = try {
        Files.newInputStream(path).use { it.readNBytes(8).contentEquals(PNG_SIG) }
    } catch (e: Exception) { false }

    private fun loadImage(path: Path, quiet: Boolean = false) {
        val fileName = nameWithoutExt(path.fileName.toString())
        if (!isPng(path)) return
        if (!hasPngSignature(path)) {
            if (badWarned.add(fileName)) FishUtil.addChatMessage(Component.literal("§c[$tag] '$fileName' is not a real PNG file, skipping"))
            return
        }
        try {
            Files.newInputStream(path).use { input ->
                val img = NativeImage.read(input)
                val w = img.width
                val h = img.height
                val suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 5)
                val safe = fileName.lowercase(Locale.ROOT).replace(" ", "_")
                val id = Identifier.fromNamespaceAndPath("fishmod", "$idPrefix$safe${suffix}f")
                Minecraft.getInstance().execute {
                    FishDiag.guard("$diag.4", "registering image texture '$fileName' (${w}x$h) failed") {
                        val tex = DynamicTexture({ id.toString() }, img)
                        Minecraft.getInstance().textureManager.register(id, tex)
                        val prev = loaded.put(fileName, ImageData(id, w, h))
                        if (prev != null) {
                            try {
                                Minecraft.getInstance().textureManager.release(prev.id)
                            } catch (e: Exception) {
                                FishDiag.fail("$diag.5", "releasing previous image '$fileName' failed", e)
                            }
                        }
                        if (!quiet) FishUtil.addChatMessage(Component.literal("§a[$tag] Loaded image: §f$fileName §7(${w}x$h)"))
                    }
                }
            }
        } catch (e: Exception) {
            FishDiag.fail("$diag.6", "failed to load image '$fileName'", e)
            FishUtil.addChatMessage(Component.literal("§c[$tag] Failed to load image '$fileName': ${e.message}"))
        }
    }

    private fun unloadImage(fileName: String) {
        val data = loaded.remove(fileName) ?: return
        Minecraft.getInstance().execute {
            try {
                Minecraft.getInstance().textureManager.release(data.id)
            } catch (e: Exception) {
                FishDiag.fail("$diag.7", "releasing image '$fileName' failed", e)
            }
        }
    }

    fun getImageId(name: String): Identifier? = loaded[name]?.id

    fun getImageSize(name: String): IntArray? = loaded[name]?.let { intArrayOf(it.width, it.height) }

    fun getImageNames(): List<String> {
        val names = ArrayList<String>()
        names.add(NO_IMAGE)
        val sorted = ArrayList(loaded.keys)
        sorted.sortWith(String.CASE_INSENSITIVE_ORDER)
        names.addAll(sorted)
        return names
    }

    private fun nameWithoutExt(s: String): String {
        val dot = s.lastIndexOf('.')
        return if (dot < 0) s else s.substring(0, dot)
    }

    private class ImageData(val id: Identifier, val width: Int, val height: Int)

    private companion object {
        val PNG_SIG = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
    }
}
