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

    private const val MAX_FRAMES = 16
    private const val FRAME_MS = 100L

    @Volatile private var ownIds: List<Identifier> = emptyList()
    @Volatile private var ownLoaded = false
    private var lastSent: String? = null

    private val hashByUuid = ConcurrentHashMap<String, String>()
    private val texByHash = ConcurrentHashMap<String, List<Identifier>>()

    private fun frame(ids: List<Identifier>): Identifier? =
        if (ids.isEmpty()) null else ids[(System.currentTimeMillis() / FRAME_MS % ids.size).toInt()]

    private fun register(prefix: String, frames: List<NativeImage>): List<Identifier> {
        val tm = Minecraft.getInstance().textureManager
        return frames.mapIndexed { i, img ->
            val id = Identifier.fromNamespaceAndPath("fishmod", "${prefix}_$i")
            tm.register(id, DynamicTexture({ id.toString() }, img))
            id
        }
    }
    private val pending = ConcurrentHashMap.newKeySet<String>()

    @JvmStatic
    fun folder(): Path { Files.createDirectories(DIR); return DIR }

    @JvmStatic
    fun ownTexture(): Identifier? {
        if (!FishSettings.customCapeEnabled) return null
        if (!ownLoaded) { ownLoaded = true; reloadOwn() }
        return frame(ownIds)
    }

    @JvmStatic
    fun hasOthers(): Boolean = hashByUuid.isNotEmpty()

    @JvmStatic
    fun textureFor(uuidNoDashes: String): Identifier? {
        if (!FishSettings.showOthersCapes) return null
        val hash = hashByUuid[uuidNoDashes] ?: return null
        texByHash[hash]?.let { return frame(it) }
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
                val ids = texByHash.remove(h) ?: continue
                FishDiag.guard("CustomCape.1", "releasing cape texture failed") { ids.forEach(mc.textureManager::release) }
            }
        }
    }

    private fun fetch(hash: String) {
        HypixelApi.fetchCape(hash) { bytes ->
            val frames = decode(bytes) ?: return@fetchCape
            Minecraft.getInstance().execute {
                try {
                    if (hash !in hashByUuid.values) { frames.forEach { it.close() }; return@execute }
                    texByHash[hash] = register("cape_$hash", frames)
                } catch (t: Throwable) {
                    FishDiag.fail("CustomCape.2", "registering cape $hash failed", t)
                }
            }
        }
    }

    private fun decode(bytes: ByteArray?): List<NativeImage>? {
        if (bytes == null || bytes.isEmpty() || bytes.size > MAX_BYTES) return null
        return try {
            val img = NativeImage.read(bytes)
            val fh = img.width / 2
            val n = if (fh > 0 && img.height % fh == 0) img.height / fh else 0
            if (img.width % 2 != 0 || img.width < W || img.width > 512 || n !in 1..MAX_FRAMES) { img.close(); return null }
            if (n == 1) return listOf(img)
            img.use { List(n) { f -> NativeImage(NativeImage.Format.RGBA, it.width, fh, false).apply {
                for (y in 0 until fh) for (x in 0 until it.width) setPixel(x, y, it.getPixel(x, f * fh + y))
            } } }
        } catch (t: Throwable) {
            null
        }
    }

    private fun reloadOwn() {
        val bytes = try { if (Files.exists(OWN)) Files.readAllBytes(OWN) else null } catch (e: Exception) { null }
        val frames = decode(bytes)
        if (bytes != null && frames == null) FishUtil.addChatMessage(Component.literal("§c[Cape] cape.png is too big or the wrong shape (max 256 KB)"))
        Minecraft.getInstance().execute {
            try {
                val old = ownIds
                ownIds = emptyList()
                old.forEach(Minecraft.getInstance().textureManager::release)
                if (frames != null) ownIds = register("cape_own", frames)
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
            IntArray(W * H) { i -> img.getPixel(i % W * img.width / W, i / W * img.width / 2 / H) }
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
    fun imageNames(): List<String> = listOf(DRAWN) + CapePresets.names() + try {
        Files.list(folder()).use { s ->
            s.map { it.fileName.toString() }.filter { it.lowercase().endsWith(".png") && it != OWN.fileName.toString() }.sorted().toList()
        }
    } catch (t: Throwable) {
        emptyList()
    }

    private fun setOwnBytes(bytes: ByteArray): Boolean {
        val frames = decode(bytes) ?: return false
        frames.forEach { it.close() }
        Files.createDirectories(DIR)
        Files.write(OWN, bytes)
        ownLoaded = true
        reloadOwn()
        return true
    }

    @JvmField var saveName = ""

    @JvmStatic
    fun saveCurrent() {
        if (!Files.exists(OWN)) { FishUtil.addChatMessage(Component.literal("§c[Cape] Nothing to save yet")); return }
        val base = saveName.replace(Regex("[^A-Za-z0-9 _-]"), "").trim().take(32)
        val name = if (base.isEmpty()) (1..999).map { "Saved $it.png" }.first { !Files.exists(DIR.resolve(it)) }
            else (listOf("$base.png") + (2..999).map { "$base $it.png" }).first { !Files.exists(DIR.resolve(it)) }
        saveName = ""
        FishDiag.guard("CustomCape.7", "saving cape copy failed") {
            Files.copy(OWN, DIR.resolve(name))
            FishUtil.addChatMessage(Component.literal("§a[Cape] Saved as §f$name"))
        }
    }

    @JvmStatic
    fun deleteSelected() {
        val name = FishSettings.capeImage
        if (name == DRAWN || name.startsWith(CapePresets.PREFIX) || name == OWN.fileName.toString()) return
        val p = DIR.resolve(name).normalize()
        if (p.parent != DIR.normalize()) return
        FishDiag.guard("CustomCape.11", "deleting saved cape failed") {
            Files.deleteIfExists(p)
            FishSettings.capeImage = DRAWN
            FishUtil.addChatMessage(Component.literal("§a[Cape] Deleted §f$name"))
        }
    }

    @JvmStatic
    fun copyShareCode() {
        if (!Files.exists(OWN)) { FishUtil.addChatMessage(Component.literal("§c[Cape] Nothing to share yet")); return }
        FishDiag.guard("CustomCape.8", "copying cape code failed") {
            Minecraft.getInstance().keyboardHandler.clipboard = "fcape:" + Base64.getEncoder().encodeToString(Files.readAllBytes(OWN))
            FishUtil.addChatMessage(Component.literal("§a[Cape] Cape code copied, send it to a friend"))
        }
    }

    @JvmStatic
    fun pasteShareCode() {
        val text = Minecraft.getInstance().keyboardHandler.clipboard.trim()
        val bytes = try { Base64.getDecoder().decode(text.removePrefix("fcape:")) } catch (e: Exception) { null }
        if (!text.startsWith("fcape:") || bytes == null || !setOwnBytes(bytes)) {
            FishUtil.addChatMessage(Component.literal("§c[Cape] Clipboard has no valid cape code"))
            return
        }
        FishSettings.capeImage = DRAWN
        FishUtil.addChatMessage(Component.literal("§a[Cape] Cape loaded, use Save Cape to keep it"))
    }

    private val recolorGen = java.util.concurrent.atomic.AtomicInteger()

    @JvmStatic
    fun recolorLater() {
        val gen = recolorGen.incrementAndGet()
        java.util.concurrent.CompletableFuture.runAsync({
            Minecraft.getInstance().execute {
                if (gen == recolorGen.get() && FishSettings.capeImage.startsWith(CapePresets.PREFIX)) useImage(FishSettings.capeImage)
            }
        }, java.util.concurrent.CompletableFuture.delayedExecutor(400, java.util.concurrent.TimeUnit.MILLISECONDS))
    }

    private fun recolor(px: IntArray): IntArray {
        val lum = FloatArray(px.size) { i -> val c = px[i]; ((c ushr 16 and 0xFF) * 0.3f + (c ushr 8 and 0xFF) * 0.59f + (c and 0xFF) * 0.11f) }
        val lo = lum.min()
        val span = (lum.max() - lo).coerceAtLeast(1f)
        val a = FishSettings.capePresetDark
        val b = FishSettings.capePresetColor
        return IntArray(px.size) { i ->
            val k = (lum[i] - lo) / span
            fun ch(s: Int) = ((a ushr s and 0xFF) * (1 - k) + (b ushr s and 0xFF) * k).toInt() shl s
            (0xFF shl 24) or ch(16) or ch(8) or ch(0)
        }
    }

    @JvmStatic
    fun useImage(name: String) {
        if (name == DRAWN) return
        if (name.startsWith(CapePresets.PREFIX)) {
            val sheet = CapePresets.sheet(name)?.let { if (FishSettings.capePresetRecolor) recolor(it) else it } ?: return
            FishDiag.guard("CustomCape.9", "saving cape preset failed") { val w = CapePresets.width(name); writeOwn(sheet, w, sheet.size / w) }
            return
        }
        val raw = try { Files.readAllBytes(DIR.resolve(name)) } catch (t: Throwable) { null }
        if (raw != null && (decode(raw)?.also { f -> f.forEach { it.close() } }?.size ?: 0) > 1) {
            FishDiag.guard("CustomCape.10", "loading animated cape failed") { setOwnBytes(raw) }
            return
        }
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
        val k = img?.let { if (it.width >= W && it.height % (it.width / 2) == 0) listOf(8, 4, 2, 1).first { s -> it.width >= W * s } else 1 } ?: 1
        val full = img?.use { i -> IntArray(W * k * H * k) { n -> i.getPixel(n % (W * k) * i.width / (W * k), n / (W * k) * i.width / 2 / (H * k)) } }
            ?: IntArray(W * H) { BASE }
        mc.showScreen(CapeEditorScreen(mc.curScreen, full, k, BASE) { px, s ->
            FishSettings.capeImage = DRAWN
            writeOwn(px, W * s, H * s)
        })
    }
}
