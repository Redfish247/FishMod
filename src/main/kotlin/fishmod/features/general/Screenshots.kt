package fishmod.features.general

import com.mojang.blaze3d.platform.NativeImage
import fishmod.compat.curScreen
import fishmod.compat.showScreen
import fishmod.utils.FishUtil
import fishmod.utils.config.FishPaths
import fishmod.utils.config.values.FishSettings
import fishmod.utils.debug.FishDiag
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback
import net.fabricmc.fabric.api.client.command.v2.ClientCommands
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.fabricmc.fabric.api.client.screen.v1.Screens
import net.minecraft.client.gui.screens.ChatScreen
import net.minecraft.client.gui.screens.PauseScreen
import net.minecraft.client.renderer.RenderPipelines
import net.minecraft.client.renderer.texture.DynamicTexture
import net.minecraft.network.chat.ClickEvent
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.contents.TranslatableContents
import net.minecraft.resources.Identifier
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.nio.file.Paths
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import javax.imageio.ImageIO

object Screenshots {

    class Tex(val id: Identifier, val w: Int, val h: Int)

    private class Slot { @Volatile var tex: Tex? = null; @Volatile var failed = false }

    private val loader = Executors.newSingleThreadExecutor { r -> Thread(r, "FishMod-Screenshots").apply { isDaemon = true } }
    private val counter = AtomicInteger()
    private val cache = LinkedHashMap<String, Slot>(32, 0.75f, true)
    private val favFile = Paths.get(FishPaths.CONFIG_PATH + "screenshot_favorites.txt")
    private var favs: MutableSet<String>? = null
    @Volatile var favVersion = 0
    private val mtimes = HashMap<File, Long>()
    private var toastCheckAt = 0L

    private var toastFile: File? = null
    private var toastAt = 0L
    private var toastHeld = 0L
    private var confirmDelete = false
    private var openManager = 0

    private val BTN = Identifier.withDefaultNamespace("widget/button")
    private val BTN_HOVER = Identifier.withDefaultNamespace("widget/button_highlighted")
    private const val TOAST_MS = 6000L
    private const val FLASH_MS = 250L
    private const val SLIDE_MS = 300L
    private const val TW = 150
    private const val TH = 84
    private const val BH = 14
    private const val PAD = 4
    private const val MAX_CACHED = 80
    private val BUTTONS = arrayOf("Copy", "Fav", "Delete", "View")

    fun init() {
        fishmod.utils.rendering.FishHudLayer.addLast(Identifier.fromNamespaceAndPath("fishmod", "screenshot_toast")) { ctx, _ ->
            try { drawToast(ctx) } catch (t: Throwable) { FishDiag.fail("Screenshots.1", "screenshot toast draw failed", t) }
        }
        ScreenEvents.AFTER_INIT.register(ScreenEvents.AfterInit { mc, screen, _, _ ->
            if (screen is PauseScreen && FishSettings.screenshotsEnabled) try { addPauseButton(mc, screen) } catch (t: Throwable) {
                FishDiag.fail("Screenshots.5", "pause screenshot button failed", t)
            }
            if (screen !is ChatScreen) return@AfterInit
            ScreenMouseEvents.allowMouseClick(screen).register(ScreenMouseEvents.AllowMouseClick { _, click ->
                try { !(click.button() == 0 && toastClick(click.x(), click.y())) } catch (t: Throwable) {
                    FishDiag.fail("Screenshots.2", "screenshot toast click failed", t); true
                }
            })
        })
        ClientTickEvents.END_CLIENT_TICK.register(ClientTickEvents.EndTick { mc ->
            if (openManager > 0 && --openManager == 0 && mc.curScreen == null) mc.showScreen(ScreenshotScreen())
        })
        ClientCommandRegistrationCallback.EVENT.register { d, _ ->
            d.register(ClientCommands.literal("screenshots").executes { openManager = 2; 1 })
        }
    }

    private fun addPauseButton(mc: Minecraft, screen: PauseScreen) {
        val icons = Screens.getWidgets(screen).filter { it.width == it.height && it.width in 16..24 }
        val last = icons.maxByOrNull { it.x }
        val s = last?.width ?: 20
        val gap = if (last == null) 4 else icons.filter { it.y == last.y && it !== last }.map { last.x - it.x - it.width }.filter { it >= 0 }.minOrNull() ?: 4
        val shift = (s + gap) / 2
        if (last != null) icons.filter { it.y == last.y }.forEach { it.x -= shift }
        val bx = last?.let { it.x + it.width + gap } ?: 4
        val by = last?.y ?: 4
        ScreenEvents.afterExtract(screen).register(ScreenEvents.AfterExtract { _, ctx, mx, my, _ ->
            val hover = mx in bx until bx + s && my in by until by + s
            ctx.blitSprite(RenderPipelines.GUI_TEXTURED, if (hover) BTN_HOVER else BTN, bx, by, s, s)
            val cx = bx + s / 2; val cy = by + s / 2
            ctx.fill(cx - 6, cy - 3, cx + 6, cy + 5, 0xFF3F3F3F.toInt())
            ctx.fill(cx - 5, cy - 2, cx + 5, cy + 4, 0xFF8A8A8A.toInt())
            ctx.fill(cx - 3, cy - 5, cx + 1, cy - 3, 0xFF3F3F3F.toInt())
            ctx.fill(cx + 3, cy - 1, cx + 5, cy, 0xFFFFE070.toInt())
            ctx.fill(cx - 3, cy - 1, cx + 2, cy + 4, 0xFF3F3F3F.toInt())
            ctx.fill(cx - 2, cy, cx + 1, cy + 3, 0xFF4DA3FF.toInt())
            if (hover) ctx.setTooltipForNextFrame(mc.font, Component.literal("Screenshots"), mx, my)
            if (hover) ctx.extractDeferredElements(mx, my, 0f)
        })
        ScreenMouseEvents.allowMouseClick(screen).register(ScreenMouseEvents.AllowMouseClick { _, click ->
            val hit = click.button() == 0 && click.x() >= bx && click.x() < bx + s && click.y() >= by && click.y() < by + s
            if (hit) mc.showScreen(ScreenshotScreen())
            !hit
        })
    }

    fun dir(): File = File(Minecraft.getInstance().gameDirectory, "screenshots")

    fun list(): List<File> {
        val files = (dir().listFiles { f -> f.isFile && f.name.endsWith(".png", true) } ?: emptyArray()).map { it to it.lastModified() }
        mtimes.clear()
        files.forEach { mtimes[it.first] = it.second }
        return files.sortedByDescending { it.second }.map { it.first }
    }

    fun mtime(f: File): Long = mtimes.getOrPut(f) { f.lastModified() }

    @JvmStatic
    fun onChat(message: Component): Boolean {
        if (!FishSettings.screenshotsEnabled || !FishSettings.screenshotToast) return false
        val tc = message.contents as? TranslatableContents ?: return false
        if (tc.key != "screenshot.success") return false
        val link = tc.args.firstOrNull() as? Component ?: return false
        val file = (link.style.clickEvent as? ClickEvent.OpenFile)?.file() ?: return false
        toastFile = file
        toastAt = System.currentTimeMillis()
        confirmDelete = false
        return true
    }

    private fun toastBox(gw: Int, gh: Int): IntArray {
        val w = TW + PAD * 2
        val h = TH + BH + PAD * 3 + 10
        return intArrayOf(gw - w - 6, gh - h - 18, w, h)
    }

    private fun toastAlive(): Boolean {
        val f = toastFile ?: return false
        val now = System.currentTimeMillis()
        if (Minecraft.getInstance().curScreen is ChatScreen) toastAt = maxOf(toastAt, now - TOAST_MS + 1500)
        if (now - toastAt > TOAST_MS) { toastFile = null; return false }
        if (now - toastCheckAt >= 500) {
            toastCheckAt = now
            if (!f.exists()) { toastFile = null; return false }
        }
        return true
    }

    private fun drawToast(ctx: GuiGraphicsExtractor) {
        if (!toastAlive()) return
        val f = toastFile ?: return
        val mc = Minecraft.getInstance()
        val age = System.currentTimeMillis() - toastAt
        if (age < FLASH_MS) ctx.fill(0, 0, ctx.guiWidth(), ctx.guiHeight(), ((1f - age / FLASH_MS.toFloat()) * 0xA0).toInt() shl 24 or 0xFFFFFF)
        val (x0, y, w, h) = toastBox(ctx.guiWidth(), ctx.guiHeight()).let { arrayOf(it[0], it[1], it[2], it[3]) }
        val t = (age / SLIDE_MS.toFloat()).coerceIn(0f, 1f)
        val x = x0 + ((1f - (1f - (1f - t) * (1f - t) * (1f - t))) * (w + 12)).toInt()
        ctx.fill(x, y, x + w, y + h, 0xE0101218.toInt())
        ctx.outline(x, y, w, h, 0xFF4DA3FF.toInt())
        ctx.text(mc.font, "Screenshot saved", x + PAD, y + PAD, 0xFFFFFFFF.toInt(), true)
        if (isFav(f)) ctx.text(mc.font, "★", x + w - PAD - mc.font.width("★"), y + PAD, 0xFFFFD84D.toInt(), true)
        drawFitted(ctx, f, x + PAD, y + PAD + 10, TW, TH, true)
        val chat = mc.curScreen is ChatScreen
        val mx = if (chat) (mc.mouseHandler.xpos() * ctx.guiWidth() / mc.window.screenWidth).toInt() else -1
        val my = if (chat) (mc.mouseHandler.ypos() * ctx.guiHeight() / mc.window.screenHeight).toInt() else -1
        val by = y + PAD * 2 + 10 + TH
        val bw = (TW - PAD * (BUTTONS.size - 1)) / BUTTONS.size
        for (i in BUTTONS.indices) {
            val bx = x + PAD + i * (bw + PAD)
            val hover = mx in bx until bx + bw && my in by until by + BH
            ctx.fill(bx, by, bx + bw, by + BH, if (hover) 0xFF2E3A50.toInt() else 0xFF1C2230.toInt())
            val label = when {
                i == 1 && isFav(f) -> "Unfav"
                i == 2 && confirmDelete -> "Sure?"
                else -> BUTTONS[i]
            }
            val col = if (i == 2 && confirmDelete) 0xFFFF5555.toInt() else 0xFFE0E0E0.toInt()
            ctx.text(mc.font, label, bx + (bw - mc.font.width(label)) / 2, by + 3, col, false)
        }
        if (!chat) ctx.text(mc.font, "Open chat to use", x + PAD, y + h + 2, 0xFF9AA0AA.toInt(), true)
    }

    private fun toastClick(cx: Double, cy: Double): Boolean {
        if (!toastAlive()) return false
        val f = toastFile ?: return false
        val mc = Minecraft.getInstance()
        val (x, y, w, h) = toastBox(mc.window.guiScaledWidth, mc.window.guiScaledHeight).let { arrayOf(it[0], it[1], it[2], it[3]) }
        if (cx < x || cx >= x + w || cy < y || cy >= y + h) return false
        val by = y + PAD * 2 + 10 + TH
        val bw = (TW - PAD * (BUTTONS.size - 1)) / BUTTONS.size
        if (cy >= by && cy < by + BH) {
            val i = ((cx - x - PAD) / (bw + PAD)).toInt()
            when (i) {
                0 -> copy(f)
                1 -> toggleFav(f)
                2 -> if (confirmDelete) { delete(f); toastFile = null } else confirmDelete = true
                3 -> { mc.showScreen(ScreenshotScreen(f)); toastFile = null }
            }
        } else {
            mc.showScreen(ScreenshotScreen(f)); toastFile = null
        }
        return true
    }

    fun drawFitted(ctx: GuiGraphicsExtractor, f: File, x: Int, y: Int, w: Int, h: Int, thumb: Boolean) {
        ctx.fill(x, y, x + w, y + h, 0xFF000000.toInt())
        val t = texture(f, thumb) ?: return
        val s = minOf(w.toDouble() / t.w, h.toDouble() / t.h)
        val dw = (t.w * s).toInt().coerceAtLeast(1)
        val dh = (t.h * s).toInt().coerceAtLeast(1)
        ctx.blit(RenderPipelines.GUI_TEXTURED, t.id, x + (w - dw) / 2, y + (h - dh) / 2, 0f, 0f, dw, dh, dw, dh, -1)
    }

    fun texture(f: File, thumb: Boolean): Tex? {
        val key = (if (thumb) "t:" else "f:") + f.absolutePath + ":" + mtime(f)
        val slot = cache[key]
        if (slot != null) return slot.tex
        evict()
        val s = Slot()
        cache[key] = s
        val max = if (thumb) 320 else 2048
        loader.execute {
            try {
                val img = ImageIO.read(f) ?: throw IllegalStateException("unreadable")
                val native = toNative(img, max)
                val name = "shot/" + counter.incrementAndGet()
                Minecraft.getInstance().execute {
                    try {
                        val id = Identifier.fromNamespaceAndPath("fishmod", name)
                        Minecraft.getInstance().textureManager.register(id, DynamicTexture({ id.toString() }, native))
                        s.tex = Tex(id, native.width, native.height)
                    } catch (t: Throwable) {
                        native.close(); s.failed = true
                        FishDiag.fail("Screenshots.3", "screenshot texture register failed", t)
                    }
                }
            } catch (t: Throwable) {
                s.failed = true
            }
        }
        return null
    }

    private fun evict() {
        val tm = Minecraft.getInstance().textureManager
        while (cache.size >= MAX_CACHED) {
            val victim = cache.entries.firstOrNull { it.value.tex != null || it.value.failed } ?: return
            cache.remove(victim.key)
            victim.value.tex?.let { try { tm.release(it.id) } catch (_: Throwable) {} }
        }
    }

    private fun toNative(src: BufferedImage, max: Int): NativeImage {
        val s = minOf(1.0, max.toDouble() / maxOf(src.width, src.height))
        val tw = maxOf(1, (src.width * s).toInt())
        val th = maxOf(1, (src.height * s).toInt())
        val dst = BufferedImage(tw, th, BufferedImage.TYPE_INT_ARGB)
        val g = dst.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
        g.drawImage(src, 0, 0, tw, th, null)
        g.dispose()
        val bos = ByteArrayOutputStream()
        ImageIO.write(dst, "png", bos)
        return NativeImage.read(ByteArrayInputStream(bos.toByteArray()))
    }

    private fun favSet(): MutableSet<String> = favs ?: run {
        val s = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
        favs = s
        loader.execute {
            try { if (Files.exists(favFile)) Files.readAllLines(favFile).filterTo(s) { it.isNotBlank() } } catch (_: Exception) {}
            favVersion++
        }
        s
    }

    fun isFav(f: File): Boolean = f.name in favSet()

    fun toggleFav(f: File) {
        val s = favSet()
        if (!s.remove(f.name)) s.add(f.name)
        favVersion++
        saveFavs()
    }

    private fun saveFavs() {
        val s = favSet()
        loader.execute {
            try {
                Files.createDirectories(favFile.parent)
                Files.write(favFile, s.sorted())
            } catch (e: Exception) {
                FishDiag.fail("Screenshots.4", "screenshot favourites save failed", e)
            }
        }
    }

    fun delete(f: File) {
        if (!f.delete()) { FishUtil.addChatMessage(Component.literal("§cCouldn't delete ${f.name}")); return }
        if (favSet().remove(f.name)) saveFavs()
    }

    fun rename(f: File, name: String): File? {
        if (name.isEmpty() || name.any { it in "\\/:*?\"<>|" }) return null
        val target = File(f.parentFile, "$name.png")
        if (target == f) return f
        if (target.exists() || !f.renameTo(target)) { FishUtil.addChatMessage(Component.literal("§cCouldn't rename to ${target.name}")); return null }
        if (favSet().remove(f.name)) { favSet().add(target.name); saveFavs() }
        if (toastFile == f) toastFile = target
        return target
    }

    fun open(f: File) = fishmod.compat.GLFW.openUri(f.toURI())

    fun copy(f: File) {
        val mc = Minecraft.getInstance()
        if (!System.getProperty("os.name").lowercase().contains("win")) {
            mc.keyboardHandler.clipboard = f.absolutePath
            FishUtil.addChatMessage(Component.literal("§aCopied screenshot path."))
            return
        }
        val path = f.absolutePath.replace("'", "''")
        loader.execute {
            try {
                val p = ProcessBuilder("powershell", "-NoProfile", "-STA", "-Command",
                    "Add-Type -AssemblyName System.Windows.Forms,System.Drawing; " +
                        "\$i=[System.Drawing.Image]::FromFile('$path'); [System.Windows.Forms.Clipboard]::SetImage(\$i); \$i.Dispose()")
                    .redirectErrorStream(true).start()
                p.inputStream.readAllBytes()
                val ok = p.waitFor() == 0
                mc.execute { FishUtil.addChatMessage(Component.literal(if (ok) "§aCopied screenshot to clipboard." else "§cCopy failed.")) }
            } catch (e: Exception) {
                mc.execute { FishUtil.addChatMessage(Component.literal("§cCopy failed.")) }
            }
        }
    }
}
