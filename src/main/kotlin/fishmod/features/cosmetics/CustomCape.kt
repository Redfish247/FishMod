package fishmod.features.cosmetics

import com.mojang.blaze3d.platform.NativeImage
import fishmod.compat.curScreen
import fishmod.compat.showScreen
import fishmod.utils.FishUtil
import fishmod.utils.HypixelApi
import fishmod.utils.config.values.FishSettings
import fishmod.utils.debug.FishDiag
import net.fabricmc.loader.api.FabricLoader
import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.texture.DynamicTexture
import net.minecraft.network.chat.Component
import net.minecraft.resources.Identifier
import java.nio.file.Files
import java.nio.file.Path
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap

object CustomCape {

    const val W = 64
    const val H = 32
    const val FRONT_W = 10
    const val FRONT_H = 16
    private const val BASE = 0xFF3A3A3A.toInt()
    private const val MAX_BYTES = 256 * 1024
    private val HASH = Regex("^[0-9a-f]{64}$")

    private val DIR: Path = FabricLoader.getInstance().configDir.resolve("FishMod").resolve("cape")
    private val OWN: Path = DIR.resolve("cape.png")

    private val ownId: Identifier = Identifier.fromNamespaceAndPath("fishmod", "cape_own")
    @Volatile private var ownLoaded = false
    @Volatile private var ownReady = false
    private var lastSent: String? = null

    private val hashByUuid = ConcurrentHashMap<String, String>()
    private val texByHash = ConcurrentHashMap<String, Identifier>()
    private val pending = ConcurrentHashMap.newKeySet<String>()

    @JvmStatic
    fun folder(): Path { Files.createDirectories(DIR); return DIR }

    @JvmStatic
    fun ownTexture(): Identifier? {
        if (!FishSettings.customCapeEnabled) return null
        if (!ownLoaded) { ownLoaded = true; reloadOwn() }
        return if (ownReady) ownId else null
    }

    @JvmStatic
    fun textureFor(uuidNoDashes: String): Identifier? {
        if (!FishSettings.showOthersCapes) return null
        val hash = hashByUuid[uuidNoDashes] ?: return null
        texByHash[hash]?.let { return it }
        if (pending.add(hash)) fetch(hash)
        return null
    }

    @JvmStatic
    fun acceptCapes(queried: Set<String>, capes: Map<String, String>) {
        if (!FishSettings.showOthersCapes) { clearAll(); return }
        for (u in queried) {
            val h = capes[u]?.lowercase()
            if (h != null && HASH.matches(h)) hashByUuid[u] = h else hashByUuid.remove(u)
        }
        hashByUuid.keys.retainAll(queried)
        releaseUnused()
    }

    @JvmStatic
    fun clearAll() {
        hashByUuid.clear()
        releaseUnused()
    }

    private fun releaseUnused() {
        val used = HashSet(hashByUuid.values)
        val gone = texByHash.keys.filter { it !in used }
        if (gone.isEmpty()) return
        val mc = Minecraft.getInstance()
        mc.execute {
            for (h in gone) {
                if (h in hashByUuid.values) continue
                val id = texByHash.remove(h) ?: continue
                FishDiag.guard("CustomCape.1", "releasing cape texture failed") { mc.textureManager.release(id) }
            }
        }
    }

    private fun fetch(hash: String) {
        HypixelApi.fetchCape(hash) { bytes ->
            val img = decode(bytes)
            if (img == null) return@fetchCape
            Minecraft.getInstance().execute {
                try {
                    if (hash !in hashByUuid.values) { img.close(); return@execute }
                    val id = Identifier.fromNamespaceAndPath("fishmod", "cape_$hash")
                    Minecraft.getInstance().textureManager.register(id, DynamicTexture({ id.toString() }, img))
                    texByHash[hash] = id
                } catch (t: Throwable) {
                    FishDiag.fail("CustomCape.2", "registering cape $hash failed", t)
                }
            }
        }
    }

    private fun decode(bytes: ByteArray?): NativeImage? {
        if (bytes == null || bytes.isEmpty() || bytes.size > MAX_BYTES) return null
        return try {
            val img = NativeImage.read(bytes)
            if (img.width != img.height * 2 || img.width < W || img.width > 512) { img.close(); null } else img
        } catch (t: Throwable) {
            null
        }
    }

    private fun reloadOwn() {
        val bytes = try { if (Files.exists(OWN)) Files.readAllBytes(OWN) else null } catch (e: Exception) { null }
        val img = decode(bytes)
        Minecraft.getInstance().execute {
            try {
                val tm = Minecraft.getInstance().textureManager
                if (ownReady) tm.release(ownId)
                ownReady = false
                if (img != null) {
                    tm.register(ownId, DynamicTexture({ ownId.toString() }, img))
                    ownReady = true
                }
            } catch (t: Throwable) {
                FishDiag.fail("CustomCape.4", "loading own cape failed", t)
            }
        }
    }

    @JvmStatic
    fun syncOwn(selfUuid: String) {
        val want = try { if (FishSettings.customCapeEnabled && Files.exists(OWN)) "file:" + Files.getLastModifiedTime(OWN).toMillis() else "" } catch (e: Exception) { "" }
        if (want == lastSent) return
        lastSent = want
        val b64 = if (want.isEmpty()) "" else try { Base64.getEncoder().encodeToString(Files.readAllBytes(OWN)) } catch (e: Exception) { "" }
        HypixelApi.uploadCape(selfUuid, b64).thenAccept { ok -> if (!ok && lastSent == want) lastSent = null }
    }

    private fun readFull(path: Path): IntArray? = try {
        if (!Files.exists(path)) null else NativeImage.read(Files.readAllBytes(path)).use { img ->
            IntArray(W * H) { i -> img.getPixel(i % W * img.width / W, i / W * img.height / H) }
        }
    } catch (t: Throwable) {
        null
    }


    private fun writeOwn(full: IntArray, w: Int = W, h: Int = H) {
        Files.createDirectories(DIR)
        NativeImage(NativeImage.Format.RGBA, w, h, false).use { img ->
            for (i in full.indices) img.setPixel(i % w, i / w, full[i])
            img.writeToFile(OWN)
        }
        ownLoaded = true
        reloadOwn()
    }

    const val DRAWN = "Drawn"

    @JvmStatic
    fun imageNames(): List<String> = listOf(DRAWN) + try {
        Files.list(folder()).use { s ->
            s.map { it.fileName.toString() }.filter { it.lowercase().endsWith(".png") && it != OWN.fileName.toString() }.sorted().toList()
        }
    } catch (t: Throwable) {
        emptyList()
    }

    @JvmStatic
    fun useImage(name: String) {
        if (name == DRAWN) return
        val img = try {
            NativeImage.read(Files.readAllBytes(DIR.resolve(name)))
        } catch (t: Throwable) {
            FishUtil.addChatMessage(Component.literal("§c[Cape] Could not read §f$name"))
            return
        }
        img.use {
            val full2to1 = it.width == it.height * 2
            val s = ((if (full2to1) it.width / W else maxOf(it.width / FRONT_W, it.height / FRONT_H))).coerceIn(1, 8)
            val sw = W * s
            val sh = H * s
            val base = readFull(OWN) ?: IntArray(W * H) { BASE }
            val full = if (full2to1) IntArray(sw * sh) { i -> it.getPixel(i % sw * it.width / sw, i / sw * it.height / sh) }
            else IntArray(sw * sh) { i -> base[i / sw / s * W + i % sw / s] }.also { out ->
                val fw = FRONT_W * s
                val fh = FRONT_H * s
                for (i in 0 until fw * fh) out[(s + i / fw) * sw + s + i % fw] =
                    it.getPixel(i % fw * it.width / fw, i / fw * it.height / fh) or 0xFF000000.toInt()
            }
            FishDiag.guard("CustomCape.6", "saving cape image failed") { writeOwn(full, sw, sh) }
        }
    }

    @JvmStatic
    fun openEditor() {
        val mc = Minecraft.getInstance()
        val img = try { if (Files.exists(OWN)) NativeImage.read(Files.readAllBytes(OWN)) else null } catch (t: Throwable) { null }
        val k = img?.let { if (it.width == it.height * 2) listOf(8, 4, 2, 1).first { s -> it.width >= W * s } else 1 } ?: 1
        val full = img?.use { i -> IntArray(W * k * H * k) { n -> i.getPixel(n % (W * k) * i.width / (W * k), n / (W * k) * i.height / (H * k)) } }
            ?: IntArray(W * H) { BASE }
        mc.showScreen(CapeEditorScreen(mc.curScreen, full, k, BASE) { px, s ->
            FishSettings.capeImage = DRAWN
            writeOwn(px, W * s, H * s)
        })
    }
}
