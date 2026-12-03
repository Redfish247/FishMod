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
import fishmod.compat.GLFW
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
        val FACES = arrayOf(
            intArrayOf(1, 1, 10, 16), intArrayOf(12, 1, 10, 16), intArrayOf(0, 1, 1, 16),
            intArrayOf(11, 1, 1, 16), intArrayOf(1, 0, 10, 1), intArrayOf(11, 0, 10, 1),
        )
        val FACE_NAMES = listOf("Front", "Back", "Left", "Right", "Top", "Bottom")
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

        fun faceOf(i: Int, k: Int): Int {
            val c = i % (W * k) / k
            return if (i / (W * k) / k == 0) (if (c <= 10) 0 else 1) else when { c == 0 -> 2; c <= 10 -> 3; c == 11 -> 4; else -> 5 }
        }
    }

    private var k = initialScale
    private var wk = W * k
    private var px = initial.copyOf()
    private var texels = texels(k)
    private var onCape: Set<Int> = texels.mapTo(HashSet()) { it.tex }
    private var color = CrosshairEditorScreen.PALETTE[0]
    private var mode = 0
    private var tool = 1
    private var size = 1
    private var yaw = 0.6f
    private var pitch = -0.25f
    private var face = 0
    private val history = ArrayDeque<IntArray>()
    private val pad = 12
    private var viewW = 160
    private var viewH = 160
    private var prevW = 128
    private var panelW = 0
    private var panelH = 0
    private var panelX = 0
    private var panelY = 0
    private val viewX get() = panelX + pad
    private val viewY get() = panelY + pad + 38
    private val prevX get() = viewX + viewW + 8
    private val palY get() = viewY + viewH + 8
    private val btnY get() = palY + SW * 2 + 10
    private val sideX get() = viewX + 8 * (SW + 4) + 4
    private val btnGap = 4
    private val btnW get() = (panelW - pad * 2 - btnGap * (BUTTONS.size - 1)) / BUTTONS.size
    private val btnH = 18
    private fun btnX(i: Int) = viewX + i * (btnW + btnGap)

    override fun init() {
        val vw = (this.width / UiScale.factor()).toInt()
        val vh = (this.height / UiScale.factor()).toInt()
        viewH = (vh - 140).coerceIn(140, 360)
        viewW = viewH
        prevW = viewH * 4 / 5
        panelW = viewW + 8 + prevW + pad * 2
        panelH = 38 + viewH + 8 + SW * 2 + 10 + 18 + pad * 2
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
        k = nk; wk = W * k
        px = IntArray(wk * H * k) { i -> old[i / wk * ok / k * ow + i % wk * ok / k] }
        texels = texels(k)
        onCape = texels.mapTo(HashSet()) { it.tex }
        history.clear()
    }

    private val cols get() = FACES[face][2] * k
    private val rows get() = FACES[face][3] * k
    private val cell get() = minOf(viewW.toFloat() / cols, viewH.toFloat() / rows)
    private val faceX get() = viewX + (viewW - cols * cell) / 2
    private val faceY get() = viewY + (viewH - rows * cell) / 2
    private fun texAt(c: Int, r: Int) = (FACES[face][1] * k + r) * wk + FACES[face][0] * k + c
    private fun tabW() = (viewW + 8 + prevW) / FACE_NAMES.size

    private fun cellAt(mx: Int, my: Int): Int? {
        val c = ((mx - faceX) / cell).toInt()
        val r = ((my - faceY) / cell).toInt()
        if (mx < faceX || my < faceY || c >= cols || r >= rows) return null
        return texAt(c, r)
    }

    private fun paintAt(mx: Int, my: Int): Boolean {
        val tex = cellAt(mx, my) ?: return false
        val c = if (mode == 1) color or 0xFF000000.toInt() else base
        val r = size - 1
        val col = tex % wk
        for (dy in -r..r) for (dx in -r..r) {
            if (col + dx !in 0 until wk) continue
            val i = tex + dy * wk + dx
            if (i in onCape && faceOf(i, k) == faceOf(tex, k)) px[i] = c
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
        if (ScreenTheme.inside(mx, my, prevX, viewY, prevW, viewH)) { mode = 3; return true }
        for (i in FACE_NAMES.indices) {
            if (ScreenTheme.inside(mx, my, viewX + i * tabW(), viewY - 14, tabW() - 2, 11)) { face = i; return true }
        }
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
        if ((mode == 1 || mode == 2) && paintAt(UiScale.vx(click.x()), UiScale.vx(click.y()))) return true
        return super.mouseDragged(click, dragX, dragY)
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
        val cx = prevX + prevW / 2f
        val cy = viewY + viewH / 2f
        UiRecorder.fillRect(prevX.toFloat(), viewY.toFloat(), prevW.toFloat(), viewH.toFloat(), 0xFF1B1B1B.toInt())
        val shown = ArrayList<Triple<Texel, FloatArray, Float>>()
        for (t in texels) {
            val n = rot(t.n)
            if (n[2] >= -0.01f) continue
            shown.add(Triple(t, rot(t.p), 0.7f + 0.3f * -n[2]))
        }
        shown.sortByDescending { it.second[2] }
        val s = viewH / 23f
        val h = s * 0.52f / k
        for ((t, p, light) in shown) {
            val u = rot(t.u); val v = rot(t.v)
            val sx = cx + p[0] * s; val sy = cy + p[1] * s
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
        UiRecorder.text("Pick a side Â· Left colour Â· Right erase Â· Drag the preview to spin", (panelX + pad).toFloat(), (panelY + pad + 12).toFloat(), 6.5f, ScreenTheme.SUBTEXT_COLOR)
        val hover = cellAt(mx, my)
        UiRecorder.fillRect(viewX.toFloat(), viewY.toFloat(), viewW.toFloat(), viewH.toFloat(), 0xFF1B1B1B.toInt())
        val cz = cell
        for (r in 0 until rows) for (c in 0 until cols) {
            val tex = texAt(c, r)
            val col = if (tex == hover) color or 0xFF000000.toInt() else px[tex] or 0xFF000000.toInt()
            UiRecorder.fillRect(faceX + c * cz, faceY + r * cz, cz, cz, col)
        }
        for (i in FACE_NAMES.indices) button(FACE_NAMES[i], viewX + i * tabW(), viewY - 14, tabW() - 2, 11, mx, my, i == face)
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
