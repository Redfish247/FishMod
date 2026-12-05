package fishmod.features.general

import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.input.MouseButtonEvent
import net.minecraft.network.chat.Component
import org.lwjgl.glfw.GLFW
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date

class ScreenshotScreen(private var viewing: File? = null) : Screen(Component.literal("Screenshots")) {

    private var all: List<File> = Screenshots.list()
    private var favOnly = false
    private var scroll = 0.0
    private var confirmDelete = false
    private val buttons = ArrayList<Pair<IntArray, () -> Unit>>()
    private val dateFmt = SimpleDateFormat("yyyy-MM-dd HH:mm")

    private fun shown(): List<File> = if (favOnly) all.filter { Screenshots.isFav(it) } else all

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
        var bx = width - 10 - font.width("All") - font.width("Favourites") - font.width("Folder") - 44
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
            val label = dateFmt.format(Date(f.lastModified()))
            ctx.text(font, label, x + 2, y + ch - 10, 0xFFB0B6C0.toInt(), false)
            if (Screenshots.isFav(f)) ctx.text(font, "★", x + cw - 10, y + ch - 10, 0xFFFFD84D.toInt(), false)
            if (hover) buttons.add(intArrayOf(x, maxOf(y, top), cw, ch) to { viewing = f; confirmDelete = false })
        }
        ctx.disableScissor()
    }

    private fun drawViewer(ctx: GuiGraphicsExtractor, f: File, mx: Int, my: Int) {
        val list = shown()
        val idx = list.indexOf(f)
        ctx.text(font, f.name + if (idx >= 0) "  (${idx + 1}/${list.size})" else "", 10, 10, 0xFFFFFFFF.toInt(), true)
        Screenshots.drawFitted(ctx, f, 10, 28, width - 20, height - 56, false)
        var bx = 10
        val by = height - 22
        bx = button(ctx, "< Back", bx, by, mx, my) { viewing = null }
        bx = button(ctx, "<", bx, by, mx, my) { step(-1) }
        bx = button(ctx, ">", bx, by, mx, my) { step(1) }
        bx = button(ctx, "Copy", bx, by, mx, my) { Screenshots.copy(f) }
        bx = button(ctx, if (Screenshots.isFav(f)) "Unfavourite" else "Favourite", bx, by, mx, my) { Screenshots.toggleFav(f) }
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

    private fun step(d: Int) {
        val list = shown()
        if (list.isEmpty()) return
        val i = list.indexOf(viewing)
        viewing = list[((if (i < 0) 0 else i + d) % list.size + list.size) % list.size]
        confirmDelete = false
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
