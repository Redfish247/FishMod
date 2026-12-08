package fishmod.features.general

import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.input.CharacterEvent
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.input.MouseButtonEvent
import net.minecraft.network.chat.Component
import fishmod.compat.GLFW
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date

class ScreenshotScreen(private var viewing: File? = null) : Screen(Component.literal("Screenshots")) {

    private var all: List<File> = Screenshots.list()
    private var favOnly = false
    private var scroll = 0.0
    private var confirmDelete = false
    private var renaming: String? = null
    private var slideAt = 0L
    private var slideDir = 0
    private val buttons = ArrayList<Pair<IntArray, () -> Unit>>()
    private val dateFmt = SimpleDateFormat("yyyy-MM-dd HH:mm")

    private var shownCache: List<File> = emptyList()
    private var shownAll: List<File>? = null
    private var shownFav = false
    private var shownVer = -1

    private fun shown(): List<File> {
        if (!favOnly) return all
        if (shownAll !== all || shownFav != favOnly || shownVer != Screenshots.favVersion) {
            shownAll = all; shownFav = favOnly; shownVer = Screenshots.favVersion
            shownCache = all.filter { Screenshots.isFav(it) }
        }
        return shownCache
    }

    private fun cols() = maxOf(2, (width - 20) / 170)
    private fun cellW() = (width - 20 - (cols() - 1) * 6) / cols()
    private fun cellH() = cellW() * 9 / 16 + 12

    private fun button(ctx: GuiGraphicsExtractor, label: String, x: Int, y: Int, mx: Int, my: Int, color: Int = 0xFFE0E0E0.toInt(), action: () -> Unit): Int {
        val w = font.width(label) + 12
        val hover = mx in x until x + w && my in y until y + 16
        ctx.fill(x, y, x + w, y + 16, if (hover) 0xFF2E3A50.toInt() else 0xFF1C2230.toInt())
        ctx.text(font, label, x + 6, y + 4, color, false)
        buttons.add(intArrayOf(x, y, w, 16) to action)
        return x + w + 4
    }

    override fun extractRenderState(ctx: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, delta: Float) {
        super.extractRenderState(ctx, mouseX, mouseY, delta)
        buttons.clear()
        ctx.fill(0, 0, width, height, 0xE00A0C12.toInt())
        val v = viewing
        if (v != null) drawViewer(ctx, v, mouseX, mouseY) else drawGrid(ctx, mouseX, mouseY)
    }

    private fun drawGrid(ctx: GuiGraphicsExtractor, mx: Int, my: Int) {
        val list = shown()
        ctx.text(font, "Screenshots (${list.size})", 10, 10, 0xFFFFFFFF.toInt(), true)
        closeButton(ctx, mx, my)
        var bx = width - 30 - font.width("All") - font.width("Favourites") - font.width("Folder") - 44
        bx = button(ctx, "All", bx, 6, mx, my, if (!favOnly) 0xFF4DA3FF.toInt() else 0xFFE0E0E0.toInt()) { favOnly = false; scroll = 0.0 }
        bx = button(ctx, "Favourites", bx, 6, mx, my, if (favOnly) 0xFF4DA3FF.toInt() else 0xFFE0E0E0.toInt()) { favOnly = true; scroll = 0.0 }
        button(ctx, "Folder", bx, 6, mx, my) { Screenshots.dir().mkdirs(); Screenshots.open(Screenshots.dir()) }
        if (list.isEmpty()) {
            val s = if (favOnly) "No favourites yet" else "No screenshots yet (F2 to take one)"
            ctx.text(font, s, (width - font.width(s)) / 2, height / 2, 0xFF9AA0AA.toInt(), false)
            return
        }
        val cols = cols(); val cw = cellW(); val ch = cellH()
        val top = 28
        val rows = (list.size + cols - 1) / cols
        scroll = scroll.coerceIn(0.0, maxOf(0.0, (rows * (ch + 6) - (height - top - 6)).toDouble()))
        ctx.enableScissor(0, top, width, height)
        for (i in list.indices) {
            val x = 10 + (i % cols) * (cw + 6)
            val y = top + (i / cols) * (ch + 6) - scroll.toInt()
            if (y + ch < top || y > height) continue
            val f = list[i]
            val hover = mx in x until x + cw && my in y until y + ch && my >= top
            Screenshots.drawFitted(ctx, f, x, y, cw, ch - 12, true)
            if (hover) ctx.outline(x - 1, y - 1, cw + 2, ch + 2, 0xFF4DA3FF.toInt())
            val label = dateFmt.format(Date(Screenshots.mtime(f)))
            ctx.text(font, label, x + 2, y + ch - 10, 0xFFB0B6C0.toInt(), false)
            if (Screenshots.isFav(f)) ctx.text(font, "★", x + cw - 10, y + ch - 10, 0xFFFFD84D.toInt(), false)
            if (hover) buttons.add(intArrayOf(x, maxOf(y, top), cw, ch) to { viewing = f; confirmDelete = false })
        }
        ctx.disableScissor()
    }

    private fun drawViewer(ctx: GuiGraphicsExtractor, f: File, mx: Int, my: Int) {
        val list = shown()
        val idx = list.indexOf(f)
        val r = renaming
        if (r != null) {
            val blink = if (System.currentTimeMillis() / 500 % 2 == 0L) "_" else " "
            ctx.fill(8, 6, 12 + maxOf(160, font.width(r + "_.png")), 20, 0xFF1C2230.toInt())
            ctx.outline(8, 6, 4 + maxOf(160, font.width(r + "_.png")), 14, 0xFF4DA3FF.toInt())
            ctx.text(font, r + blink + ".png", 10, 9, 0xFFFFFFFF.toInt(), false)
        } else ctx.text(font, f.name + if (idx >= 0) "  (${idx + 1}/${list.size})" else "", 10, 10, 0xFFFFFFFF.toInt(), true)
        val peek = 34
        val iy = 28; val ih = height - 56
        val ix = peek + 8; val iw = width - (peek + 8) * 2
        val many = list.size > 1 && idx >= 0
        if (many) {
            val prev = list[(idx - 1 + list.size) % list.size]
            val next = list[(idx + 1) % list.size]
            ctx.enableScissor(0, iy, peek, iy + ih)
            Screenshots.drawFitted(ctx, prev, peek - iw, iy + ih / 8, iw, ih * 3 / 4, true)
            ctx.disableScissor()
            ctx.enableScissor(width - peek, iy, width, iy + ih)
            Screenshots.drawFitted(ctx, next, width - peek, iy + ih / 8, iw, ih * 3 / 4, true)
            ctx.disableScissor()
            ctx.fill(0, iy, peek, iy + ih, 0x99000000.toInt())
            ctx.fill(width - peek, iy, width, iy + ih, 0x99000000.toInt())
        }
        val sa = ((System.currentTimeMillis() - slideAt) / 180f).coerceIn(0f, 1f)
        val off = ((1f - sa) * (1f - sa) * 50 * slideDir).toInt()
        ctx.enableScissor(ix, iy, ix + iw, iy + ih)
        Screenshots.drawFitted(ctx, f, ix + off, iy, iw, ih, false)
        ctx.disableScissor()
        closeButton(ctx, mx, my)
        button(ctx, "< Back", width - 30 - font.width("< Back") - 12, 6, mx, my) { viewing = null; renaming = null }
        if (many) {
            arrow(ctx, "<", 0, iy, peek, ih, mx, my) { step(-1) }
            arrow(ctx, ">", width - peek, iy, peek, ih, mx, my) { step(1) }
        }
        var bx = 10
        val by = height - 22
        bx = button(ctx, "Copy", bx, by, mx, my) { Screenshots.copy(f) }
        bx = button(ctx, if (Screenshots.isFav(f)) "Unfavourite" else "Favourite", bx, by, mx, my) { Screenshots.toggleFav(f) }
        bx = button(ctx, if (r != null) "Save name" else "Rename", bx, by, mx, my, if (r != null) 0xFF4DA3FF.toInt() else 0xFFE0E0E0.toInt()) {
            if (r == null) renaming = f.name.removeSuffix(".png").removeSuffix(".PNG") else commitRename()
        }
        bx = button(ctx, "Open", bx, by, mx, my) { Screenshots.open(f) }
        button(ctx, if (confirmDelete) "Sure? Delete" else "Delete", bx, by, mx, my, if (confirmDelete) 0xFFFF5555.toInt() else 0xFFE0E0E0.toInt()) {
            if (!confirmDelete) confirmDelete = true else {
                val next = list.getOrNull(idx + 1) ?: list.getOrNull(idx - 1)
                Screenshots.delete(f)
                all = Screenshots.list()
                viewing = next?.takeIf { it.exists() }
                confirmDelete = false
            }
        }
    }

    private fun closeButton(ctx: GuiGraphicsExtractor, mx: Int, my: Int) =
        button(ctx, "X", width - 10 - font.width("X") - 12, 6, mx, my, 0xFFFF7070.toInt()) { onClose() }

    private fun arrow(ctx: GuiGraphicsExtractor, label: String, x: Int, y: Int, w: Int, h: Int, mx: Int, my: Int, action: () -> Unit) {
        val hover = mx in x until x + w && my in y until y + h
        val cy = y + h / 2
        ctx.fill(x + w / 2 - 10, cy - 14, x + w / 2 + 10, cy + 14, if (hover) 0xE02E3A50.toInt() else 0xB01C2230.toInt())
        if (hover) ctx.outline(x + w / 2 - 10, cy - 14, 20, 28, 0xFF4DA3FF.toInt())
        ctx.text(font, label, x + (w - font.width(label)) / 2, cy - 4, if (hover) 0xFFFFFFFF.toInt() else 0xFFB0B6C0.toInt(), false)
        buttons.add(intArrayOf(x, y, w, h) to action)
    }

    private fun commitRename() {
        val f = viewing ?: return
        val name = renaming?.trim() ?: return
        renaming = null
        val renamed = Screenshots.rename(f, name) ?: return
        all = Screenshots.list()
        viewing = renamed
    }

    override fun charTyped(input: CharacterEvent): Boolean {
        val r = renaming ?: return super.charTyped(input)
        val ch = input.codepointAsString()
        if (r.length < 64 && ch.none { it in "\\/:*?\"<>|" || it.isISOControl() }) renaming = r + ch
        return true
    }

    private fun step(d: Int) {
        val list = shown()
        if (list.isEmpty()) return
        val i = list.indexOf(viewing)
        viewing = list[((if (i < 0) 0 else i + d) % list.size + list.size) % list.size]
        slideAt = System.currentTimeMillis()
        slideDir = d
        confirmDelete = false
        renaming = null
    }

    override fun mouseClicked(click: MouseButtonEvent, doubled: Boolean): Boolean {
        if (click.button() == 0) {
            for ((r, action) in buttons.toList()) {
                if (click.x() >= r[0] && click.x() < r[0] + r[2] && click.y() >= r[1] && click.y() < r[1] + r[3]) { action(); return true }
            }
        }
        if (click.button() == 1 && viewing != null) { viewing = null; return true }
        return super.mouseClicked(click, doubled)
    }

    override fun mouseScrolled(mouseX: Double, mouseY: Double, horizontalAmount: Double, verticalAmount: Double): Boolean {
        if (viewing != null) step(if (verticalAmount > 0) -1 else 1) else scroll -= verticalAmount * 30
        return true
    }

    override fun keyPressed(input: KeyEvent): Boolean {
        val k = input.key()
        val r = renaming
        if (r != null) {
            when (k) {
                GLFW.GLFW_KEY_ESCAPE -> renaming = null
                GLFW.GLFW_KEY_ENTER, GLFW.GLFW_KEY_KP_ENTER -> commitRename()
                GLFW.GLFW_KEY_BACKSPACE -> renaming = r.dropLast(1)
            }
            return true
        }
        if (viewing != null) {
            when (k) {
                GLFW.GLFW_KEY_ESCAPE -> { viewing = null; return true }
                GLFW.GLFW_KEY_LEFT -> { step(-1); return true }
                GLFW.GLFW_KEY_RIGHT -> { step(1); return true }
            }
        }
        return super.keyPressed(input)
    }

    override fun isPauseScreen(): Boolean = false
}
