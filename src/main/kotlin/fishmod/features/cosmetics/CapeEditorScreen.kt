package fishmod.features.cosmetics

import fishmod.compat.showScreen
import fishmod.features.HasUiOverlay
import fishmod.features.ScreenTheme
import fishmod.utils.debug.FishDiag
import fishmod.utils.rendering.UiRecorder
import fishmod.utils.rendering.UiRenderer
import fishmod.utils.rendering.UiScale
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.input.MouseButtonEvent
import net.minecraft.network.chat.Component
import org.lwjgl.glfw.GLFW
import kotlin.math.cos
import kotlin.math.sin

class CapeEditorScreen(
    private val parent: Screen?,
    initial: IntArray,
    initialScale: Int,
    private val base: Int,
    private val onSave: (IntArray, Int) -> Unit,
) : Screen(Component.literal("Draw Cape")), HasUiOverlay {

    private class Texel(val tex: Int, val p: FloatArray, val u: FloatArray, val v: FloatArray, val n: FloatArray)

    private companion object {
        const val P = 8
        const val S = 6f
        const val COLS = 22
        const val ROWS = 17
        const val NET_W = COLS * P + 9
        const val NET_H = ROWS * P + 3
        const val PREV_W = 110
        const val SW = 12
        const val SIDE_W = 60
        const val SCRIM = 0x99000000.toInt()
        const val BG = 0xFF151515.toInt()
        const val BORDER = 0xFF2D2D2D.toInt()
        const val W = CustomCape.W
        const val H = CustomCape.H

        val SCALES = intArrayOf(1, 2, 4, 8)

        fun texels(k: Int): List<Texel> = buildList {
            fun face(u0: Int, v0: Int, cols: Int, rows: Int, origin: FloatArray, u: FloatArray, v: FloatArray, n: FloatArray) {
                for (r in 0 until rows * k) for (c in 0 until cols * k) {
                    val p = FloatArray(3) { origin[it] + (u[it] * (c + 0.5f) + v[it] * (r + 0.5f)) / k }
                    add(Texel((v0 * k + r) * W * k + u0 * k + c, p, u, v, n))
                }
            }
            val ex = floatArrayOf(1f, 0f, 0f); val mx = floatArrayOf(-1f, 0f, 0f)
            val ey = floatArrayOf(0f, 1f, 0f); val my = floatArrayOf(0f, -1f, 0f)
            val ez = floatArrayOf(0f, 0f, 1f); val mz = floatArrayOf(0f, 0f, -1f)
            face(1, 1, 10, 16, floatArrayOf(-5f, -8f, -0.5f), ex, ey, mz)
            face(12, 1, 10, 16, floatArrayOf(5f, -8f, 0.5f), mx, ey, ez)
            face(0, 1, 1, 16, floatArrayOf(-5f, -8f, 0.5f), mz, ey, mx)
            face(11, 1, 1, 16, floatArrayOf(5f, -8f, -0.5f), ez, ey, ex)
            face(1, 0, 10, 1, floatArrayOf(-5f, -8f, 0.5f), ex, mz, my)
            face(11, 0, 10, 1, floatArrayOf(-5f, 8f, -0.5f), ex, ez, ey)
        }
        val BUTTONS = listOf("Clear", "Brush", "Fill", "Pick", "Done")

        fun colX(c: Int) = c * P + when { c == 0 -> 0; c <= 10 -> 3; c == 11 -> 6; else -> 9 }
        fun faceOf(i: Int, k: Int): Int {
            val c = i % (W * k) / k
            return if (i / (W * k) / k == 0) (if (c <= 10) 0 else 1) else when { c == 0 -> 2; c <= 10 -> 3; c == 11 -> 4; else -> 5 }
        }
        fun rowY(r: Int) = r * P + if (r == 0) 0 else 3
    }

    private var k = initialScale
    private var wk = W * k
    private var cs = P / k
    private var px = initial.copyOf()
    private var texels = texels(k)
    private var onCape: Set<Int> = texels.mapTo(HashSet()) { it.tex }
    private var color = CrosshairEditorScreen.PALETTE[0]
    private var mode = 0
    private var tool = 1
    private var size = 1
    private var yaw = 0.6f
    private var pitch = -0.25f
    private var zoom = 1f
    private var ox = 0f
    private var oy = 0f
    private val history = ArrayDeque<IntArray>()
    private val pad = 12
    private val panelW = NET_W + 8 + PREV_W + pad * 2
    private val panelH = 38 + NET_H + 16 + SW * 2 + 10 + 18 + pad * 2
    private var panelX = 0
    private var panelY = 0
    private val viewX get() = panelX + pad
    private val viewY get() = panelY + pad + 38
    private val prevX get() = viewX + NET_W + 8
    private val palY get() = viewY + NET_H + 16
    private val btnY get() = palY + SW * 2 + 10
    private val sideX get() = viewX + 8 * (SW + 4) + 4
    private val btnGap = 4
    private val btnW get() = (panelW - pad * 2 - btnGap * (BUTTONS.size - 1)) / BUTTONS.size
    private val btnH = 18
    private fun btnX(i: Int) = viewX + i * (btnW + btnGap)

    override fun init() {
        val vw = (this.width / UiScale.factor()).toInt()
        val vh = (this.height / UiScale.factor()).toInt()
        panelX = (vw - panelW) / 2
        panelY = Math.max(8, (vh - panelH) / 2)
    }

    private fun snapshot() {
        history.addLast(px.copyOf())
        if (history.size > 50) history.removeFirst()
    }

    private fun undo() {
        history.removeLastOrNull()?.let { if (it.size == px.size) it.copyInto(px) }
    }

    private fun setScale(nk: Int) {
        val old = px
        val ow = wk
        val ok = k
        k = nk; wk = W * k; cs = P / k
        px = IntArray(wk * H * k) { i -> old[i / wk * ok / k * ow + i % wk * ok / k] }
        texels = texels(k)
        onCape = texels.mapTo(HashSet()) { it.tex }
        history.clear()
    }

    private fun texX(tex: Int): Int {
        val lc = tex % wk
        val l = lc / k
        return colX(if (tex / wk / k == 0 && l >= 11) l + 1 else l) + lc % k * cs
    }

    private fun texY(tex: Int): Int = rowY(tex / wk / k) + tex / wk % k * cs

    private fun clampPan() {
        ox = ox.coerceIn(0f, NET_W - NET_W / zoom)
        oy = oy.coerceIn(0f, NET_H - NET_H / zoom)
    }

    private fun setZoom(nz: Float, mx: Int, my: Int) {
        val nx = ox + (mx - viewX) / zoom
        val ny = oy + (my - viewY) / zoom
        zoom = nz
        ox = nx - (mx - viewX) / zoom
        oy = ny - (my - viewY) / zoom
        clampPan()
    }

    private fun cellAt(mx: Int, my: Int): Int? {
        if (!ScreenTheme.inside(mx, my, viewX, viewY, NET_W, NET_H)) return null
        val nx = (ox + (mx - viewX) / zoom).toInt()
        val ny = (oy + (my - viewY) / zoom).toInt()
        val c = (0 until COLS).firstOrNull { nx in colX(it) until colX(it) + P } ?: return null
        val r = (0 until ROWS).firstOrNull { ny in rowY(it) until rowY(it) + P } ?: return null
        val tc = if (r == 0 && c >= 12) c - 1 else if (r == 0 && c == 11) return null else c
        val sc = (nx - colX(c)) / cs
        val sr = (ny - rowY(r)) / cs
        return ((r * k + sr) * wk + tc * k + sc).takeIf { it in onCape }
    }

    private fun paintAt(mx: Int, my: Int): Boolean {
        val tex = cellAt(mx, my) ?: return false
        val c = if (mode == 1) color or 0xFF000000.toInt() else base
        val r = size - 1
        val col = tex % wk
        for (dy in -r..r) for (dx in -r..r) {
            if (col + dx !in 0 until wk) continue
            val i = tex + dy * wk + dx
            if (i in onCape) px[i] = c
        }
        return true
    }

    private fun applyOnce(mx: Int, my: Int) {
        val tex = cellAt(mx, my) ?: return
        if (tool == 3) { color = px[tex] or 0xFF000000.toInt(); return }
        val c = if (mode == 1) color or 0xFF000000.toInt() else base
        val old = px[tex]
        if (old == c) return
        val stack = ArrayDeque<Int>().apply { add(tex) }
        while (stack.isNotEmpty()) {
            val i = stack.removeLast()
            if (i !in onCape || px[i] != old || faceOf(i, k) != faceOf(tex, k)) continue
            px[i] = c
            if (i % wk > 0) stack.add(i - 1)
            if (i % wk < wk - 1) stack.add(i + 1)
            stack.add(i - wk); stack.add(i + wk)
        }
    }

    override fun mouseClicked(click: MouseButtonEvent, doubled: Boolean): Boolean {
        val mx = UiScale.vx(click.x())
        val my = UiScale.vx(click.y())
        if (ScreenTheme.inside(mx, my, prevX, viewY, PREV_W, NET_H)) { mode = 3; return true }
        if (click.button() == 2 && ScreenTheme.inside(mx, my, viewX, viewY, NET_W, NET_H)) { mode = 4; return true }
        if (cellAt(mx, my) != null) {
            mode = if (click.button() == 1) 2 else 1
            if (tool != 3) snapshot()
            if (tool == 1) paintAt(mx, my) else { applyOnce(mx, my); mode = 0 }
            return true
        }
        val pal = CrosshairEditorScreen.PALETTE
        for (k in pal.indices) {
            if (ScreenTheme.inside(mx, my, viewX + (k % 8) * (SW + 4), palY + (k / 8) * (SW + 2), SW, SW)) { color = pal[k]; return true }
        }
        if (ScreenTheme.inside(mx, my, sideX, palY, SIDE_W, SW)) { undo(); return true }
        if (ScreenTheme.inside(mx, my, sideX, palY + SW + 2, SIDE_W, SW)) { size = size % 3 + 1; return true }
        if (ScreenTheme.inside(mx, my, sideX + SIDE_W + 4, palY, SIDE_W, SW)) { setScale(SCALES[(SCALES.indexOf(k) + 1) % SCALES.size]); return true }
        for (i in BUTTONS.indices) {
            if (!ScreenTheme.inside(mx, my, btnX(i), btnY, btnW, btnH)) continue
            when (i) {
                0 -> { snapshot(); px.fill(base) }
                BUTTONS.size - 1 -> onClose()
                else -> tool = i
            }
            return true
        }
        return super.mouseClicked(click, doubled)
    }

    override fun mouseDragged(click: MouseButtonEvent, dragX: Double, dragY: Double): Boolean {
        if (mode == 3) {
            val f = UiScale.factor().toFloat()
            yaw += (dragX / f).toFloat() * 0.03f
            pitch = (pitch - (dragY / f).toFloat() * 0.03f).coerceIn(-1.5f, 1.5f)
            return true
        }
        if (mode == 4) {
            val f = UiScale.factor().toFloat()
            ox -= (dragX / f).toFloat() / zoom
            oy -= (dragY / f).toFloat() / zoom
            clampPan()
            return true
        }
        if ((mode == 1 || mode == 2) && paintAt(UiScale.vx(click.x()), UiScale.vx(click.y()))) return true
        return super.mouseDragged(click, dragX, dragY)
    }

    override fun mouseScrolled(mouseX: Double, mouseY: Double, horizontal: Double, vertical: Double): Boolean {
        val mx = UiScale.vx(mouseX)
        val my = UiScale.vx(mouseY)
        if (vertical == 0.0 || !ScreenTheme.inside(mx, my, viewX, viewY, NET_W, NET_H)) return super.mouseScrolled(mouseX, mouseY, horizontal, vertical)
        setZoom((if (vertical > 0) zoom * 2 else zoom / 2).coerceIn(1f, 8f), mx, my)
        return true
    }

    override fun keyPressed(input: KeyEvent): Boolean {
        if (input.key() == GLFW.GLFW_KEY_Z && input.modifiers() and GLFW.GLFW_MOD_CONTROL != 0) { undo(); return true }
        return super.keyPressed(input)
    }

    override fun mouseReleased(click: MouseButtonEvent): Boolean {
        mode = 0
        return super.mouseReleased(click)
    }

    override fun extractRenderState(ctx: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, delta: Float) {
        try {
            renderPanel(UiScale.vx(mouseX), UiScale.vx(mouseY))
        } catch (e: Exception) {
            FishDiag.fail("CapeEditorScreen.1", "cape editor render failed", e)
        }
        super.extractRenderState(ctx, mouseX, mouseY, delta)
    }

    private fun rot(a: FloatArray): FloatArray {
        val cy = cos(yaw); val sy = sin(yaw); val cp = cos(pitch); val sp = sin(pitch)
        val x1 = a[0] * cy + a[2] * sy
        val z1 = -a[0] * sy + a[2] * cy
        return floatArrayOf(x1, a[1] * cp - z1 * sp, a[1] * sp + z1 * cp)
    }

    private fun shade(c: Int, l: Float): Int {
        val r = ((c ushr 16 and 0xFF) * l).toInt()
        val g = ((c ushr 8 and 0xFF) * l).toInt()
        val b = ((c and 0xFF) * l).toInt()
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    private fun drawPreview() {
        val cx = prevX + PREV_W / 2f
        val cy = viewY + NET_H / 2f
        UiRecorder.fillRect(prevX.toFloat(), viewY.toFloat(), PREV_W.toFloat(), NET_H.toFloat(), 0xFF1B1B1B.toInt())
        val shown = ArrayList<Triple<Texel, FloatArray, Float>>()
        for (t in texels) {
            val n = rot(t.n)
            if (n[2] >= -0.01f) continue
            shown.add(Triple(t, rot(t.p), 0.7f + 0.3f * -n[2]))
        }
        shown.sortByDescending { it.second[2] }
        val h = S * 0.52f / k
        for ((t, p, light) in shown) {
            val u = rot(t.u); val v = rot(t.v)
            val sx = cx + p[0] * S; val sy = cy + p[1] * S
            val ux = u[0] * h; val uy = u[1] * h; val vx = v[0] * h; val vy = v[1] * h
            UiRecorder.quad(sx - ux - vx, sy - uy - vy, sx + ux - vx, sy + uy - vy, sx + ux + vx, sy + uy + vy, sx - ux + vx, sy - uy + vy, shade(px[t.tex], light))
        }
    }

    private fun renderPanel(mx: Int, my: Int) {
        UiRecorder.clear()
        UiRecorder.fillRect(0f, 0f, this.width / UiScale.factor(), this.height / UiScale.factor(), SCRIM)
        ScreenTheme.nPanel(panelX, panelY, panelX + panelW, panelY + panelH, 10, BG, BORDER)
        UiRecorder.fillRect((panelX + 10).toFloat(), panelY.toFloat(), (panelW - 20).toFloat(), 2f, ScreenTheme.ACCENT)
        UiRecorder.textBold("Draw Cape", (panelX + pad).toFloat(), (panelY + pad).toFloat(), 9f, ScreenTheme.TEXT_COLOR)
        UiRecorder.text("Left colour · Right erase · Scroll zoom · Middle-drag pan", (panelX + pad).toFloat(), (panelY + pad + 12).toFloat(), 6.5f, ScreenTheme.SUBTEXT_COLOR)
        val hover = cellAt(mx, my)
        val maxX = ox + NET_W / zoom
        val maxY = oy + NET_H / zoom
        for (tex in onCape) {
            val nx = texX(tex)
            val ny = texY(tex)
            if (nx < ox || ny < oy || nx + cs > maxX || ny + cs > maxY) continue
            val c = if (tex == hover) color or 0xFF000000.toInt() else px[tex] or 0xFF000000.toInt()
            UiRecorder.fillRect(viewX + (nx - ox) * zoom, viewY + (ny - oy) * zoom, cs * zoom, cs * zoom, c)
        }
        if (zoom == 1f) {
            label("Top", 1, 10, viewY - 8)
            label("Bottom", 12, 10, viewY - 8)
            label("L", 0, 1, viewY + NET_H + 2)
            label("Front", 1, 10, viewY + NET_H + 2)
            label("R", 11, 1, viewY + NET_H + 2)
            label("Back", 12, 10, viewY + NET_H + 2)
        } else UiRecorder.text("${zoom.toInt()}x", (viewX + 2).toFloat(), (viewY + 2).toFloat(), 6f, ScreenTheme.SUBTEXT_COLOR)
        drawPreview()
        val pal = CrosshairEditorScreen.PALETTE
        for (k in pal.indices) {
            val sx = viewX + (k % 8) * (SW + 4)
            val sy = palY + (k / 8) * (SW + 2)
            if (pal[k] == color) UiRecorder.fillRect((sx - 1).toFloat(), (sy - 1).toFloat(), (SW + 2).toFloat(), (SW + 2).toFloat(), ScreenTheme.ACCENT)
            UiRecorder.fillRect(sx.toFloat(), sy.toFloat(), SW.toFloat(), SW.toFloat(), pal[k])
        }
        button("Undo", sideX, palY, SIDE_W, SW, mx, my, false)
        button("Size $size", sideX, palY + SW + 2, SIDE_W, SW, mx, my, false)
        button("Res ${k}x", sideX + SIDE_W + 4, palY, SIDE_W, SW, mx, my, false)
        for (i in BUTTONS.indices) button(BUTTONS[i], btnX(i), btnY, btnW, btnH, mx, my, i == tool)
    }

    private fun label(s: String, col: Int, cols: Int, y: Int) {
        val mid = viewX + (colX(col) + colX(col + cols - 1) + P) / 2f
        UiRecorder.text(s, mid - UiRecorder.textWidth(s, 6f) / 2f, y.toFloat(), 6f, ScreenTheme.SUBTEXT_COLOR)
    }

    private fun button(label: String, x: Int, y: Int, w: Int, h: Int, mx: Int, my: Int, active: Boolean) {
        val hov = ScreenTheme.inside(mx, my, x, y, w, h)
        val bg = if (active || hov) ScreenTheme.ACCENT_HOVER else ScreenTheme.ACCENT
        if (active) ScreenTheme.nRoundedRect(x - 1, y - 1, w + 2, h + 2, h / 2 + 1, ScreenTheme.TEXT_COLOR)
        ScreenTheme.nRoundedRect(x, y, w, h, h / 2, bg)
        val ts = if (h < 16) 6.5f else 7.5f
        UiRecorder.textBold(label, x + w / 2f - UiRecorder.textWidth(label, ts) / 2f, y + (h - ts) / 2f, ts, ScreenTheme.onAccent())
    }

    override fun paintUiOverlay() {
        UiRenderer.paint(this.width, this.height, UiScale.factor())
    }

    override fun isPauseScreen(): Boolean = false

    override fun onClose() {
        FishDiag.guard("CapeEditorScreen.2", "saving cape failed") { onSave(px, k) }
        Minecraft.getInstance().showScreen(parent)
    }
}
