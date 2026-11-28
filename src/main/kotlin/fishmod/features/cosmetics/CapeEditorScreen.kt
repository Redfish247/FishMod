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
import org.lwjgl.glfw.GLFW
import net.minecraft.network.chat.Component
import kotlin.math.cos
import kotlin.math.sin

class CapeEditorScreen(
    private val parent: Screen?,
    initial: IntArray,
    private val base: Int,
    private val onSave: (IntArray) -> Unit,
) : Screen(Component.literal("Draw Cape")), HasUiOverlay {

    private class Texel(val tex: Int, val p: FloatArray, val u: FloatArray, val v: FloatArray, val n: FloatArray)

    private companion object {
        const val S = 9f
        const val VIEW = 190
        const val SW = 12
        const val SCRIM = 0x99000000.toInt()
        const val BG = 0xFF151515.toInt()
        const val BORDER = 0xFF2D2D2D.toInt()
        const val W = CustomCape.W

        val TEXELS: List<Texel> = buildList {
            fun face(u0: Int, v0: Int, cols: Int, rows: Int, origin: FloatArray, u: FloatArray, v: FloatArray, n: FloatArray) {
                for (r in 0 until rows) for (c in 0 until cols) {
                    val p = FloatArray(3) { origin[it] + u[it] * (c + 0.5f) + v[it] * (r + 0.5f) }
                    add(Texel((v0 + r) * W + u0 + c, p, u, v, n))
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
        val ON_CAPE: Set<Int> = TEXELS.mapTo(HashSet()) { it.tex }
        val BUTTONS = listOf("Clear", "Brush", "Fill", "Pick", "Done")
    }

    private val px = initial.copyOf()
    private var color = CrosshairEditorScreen.PALETTE[0]
    private var mode = 0
    private var tool = 1
    private var size = 1
    private val history = ArrayDeque<IntArray>()
    private val sideX get() = viewX + 8 * (SW + 4) + 4
    private val sideW get() = viewX + VIEW - sideX
    private val sideH = SW

    private fun snapshot() {
        history.addLast(px.copyOf())
        if (history.size > 50) history.removeFirst()
    }

    private fun undo() {
        history.removeLastOrNull()?.copyInto(px)
    }
    private var yaw = 0.35f
    private var pitch = -0.25f
    private val pad = 12
    private val panelW = maxOf(VIEW, 8 * (SW + 4)) + pad * 2
    private val panelH = 30 + VIEW + 8 + SW * 2 + 10 + 18 + pad * 2
    private var panelX = 0
    private var panelY = 0
    private val viewX get() = panelX + pad
    private val viewY get() = panelY + pad + 30
    private val palY get() = viewY + VIEW + 8
    private val btnY get() = palY + SW * 2 + 10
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

    private fun rot(a: FloatArray): FloatArray {
        val cy = cos(yaw); val sy = sin(yaw); val cp = cos(pitch); val sp = sin(pitch)
        val x1 = a[0] * cy + a[2] * sy
        val z1 = -a[0] * sy + a[2] * cy
        return floatArrayOf(x1, a[1] * cp - z1 * sp, a[1] * sp + z1 * cp)
    }

    private class Shown(val t: Texel, val sx: Float, val sy: Float, val u: FloatArray, val v: FloatArray, val depth: Float, val light: Float)

    private fun visible(): List<Shown> {
        val cx = viewX + VIEW / 2f
        val cy = viewY + VIEW / 2f
        val out = ArrayList<Shown>()
        for (t in TEXELS) {
            val n = rot(t.n)
            if (n[2] >= -0.01f) continue
            val p = rot(t.p)
            out.add(Shown(t, cx + p[0] * S, cy + p[1] * S, rot(t.u), rot(t.v), p[2], 0.55f + 0.45f * -n[2]))
        }
        out.sortByDescending { it.depth }
        return out
    }

    private fun pick(mx: Int, my: Int): Texel? {
        var hit: Texel? = null
        for (s in visible()) {
            val dx = (mx - s.sx) / S
            val dy = (my - s.sy) / S
            val det = s.u[0] * s.v[1] - s.u[1] * s.v[0]
            if (Math.abs(det) < 1e-4f) continue
            val a = (dx * s.v[1] - dy * s.v[0]) / det
            val b = (s.u[0] * dy - s.u[1] * dx) / det
            if (Math.abs(a) <= 0.5f && Math.abs(b) <= 0.5f) hit = s.t
        }
        return hit
    }

    private fun paintAt(mx: Int, my: Int): Boolean {
        val t = pick(mx, my) ?: return false
        val c = if (mode == 1) color or 0xFF000000.toInt() else base
        val r = size - 1
        val col = t.tex % W
        for (dy in -r..r) for (dx in -r..r) {
            if (col + dx !in 0 until W) continue
            val i = t.tex + dy * W + dx
            if (i in ON_CAPE) px[i] = c
        }
        return true
    }

    private fun applyOnce(mx: Int, my: Int) {
        val t = pick(mx, my) ?: return
        val c = if (mode == 1) color or 0xFF000000.toInt() else base
        if (tool == 3) { color = px[t.tex] or 0xFF000000.toInt(); return }
        val old = px[t.tex]
        if (old == c) return
        val stack = ArrayDeque<Int>().apply { add(t.tex) }
        while (stack.isNotEmpty()) {
            val i = stack.removeLast()
            if (i !in ON_CAPE || px[i] != old) continue
            px[i] = c
            if (i % W > 0) stack.add(i - 1)
            if (i % W < W - 1) stack.add(i + 1)
            stack.add(i - W); stack.add(i + W)
        }
    }

    override fun mouseClicked(click: MouseButtonEvent, doubled: Boolean): Boolean {
        val mx = UiScale.vx(click.x())
        val my = UiScale.vx(click.y())
        if (ScreenTheme.inside(mx, my, viewX, viewY, VIEW, VIEW)) {
            mode = if (pick(mx, my) == null) 3 else if (click.button() == 1) 2 else 1
            if (mode != 3 && tool != 3) snapshot()
            if (mode != 3) { if (tool == 1) paintAt(mx, my) else { applyOnce(mx, my); mode = 0 } }
            return true
        }
        val pal = CrosshairEditorScreen.PALETTE
        for (k in pal.indices) {
            if (ScreenTheme.inside(mx, my, viewX + (k % 8) * (SW + 4), palY + (k / 8) * (SW + 2), SW, SW)) { color = pal[k]; return true }
        }
        if (ScreenTheme.inside(mx, my, sideX, palY, sideW, sideH)) { undo(); return true }
        if (ScreenTheme.inside(mx, my, sideX, palY + SW + 2, sideW, sideH)) { size = size % 3 + 1; return true }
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
            yaw += (dragX / f).toFloat() * 0.02f
            pitch = (pitch - (dragY / f).toFloat() * 0.02f).coerceIn(-1.5f, 1.5f)
            return true
        }
        if (mode != 0 && paintAt(UiScale.vx(click.x()), UiScale.vx(click.y()))) return true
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

    private fun shade(c: Int, l: Float): Int {
        val r = ((c ushr 16 and 0xFF) * l).toInt()
        val g = ((c ushr 8 and 0xFF) * l).toInt()
        val b = ((c and 0xFF) * l).toInt()
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    private fun renderPanel(mx: Int, my: Int) {
        UiRecorder.clear()
        UiRecorder.fillRect(0f, 0f, this.width / UiScale.factor(), this.height / UiScale.factor(), SCRIM)
        ScreenTheme.nPanel(panelX, panelY, panelX + panelW, panelY + panelH, 10, BG, BORDER)
        UiRecorder.fillRect((panelX + 10).toFloat(), panelY.toFloat(), (panelW - 20).toFloat(), 2f, ScreenTheme.ACCENT)
        UiRecorder.textBold("Draw Cape", (panelX + pad).toFloat(), (panelY + pad).toFloat(), 9f, ScreenTheme.TEXT_COLOR)
        UiRecorder.text("Drag around the cape to spin · Left colour · Right erase", (panelX + pad).toFloat(), (panelY + pad + 12).toFloat(), 6.5f, ScreenTheme.SUBTEXT_COLOR)
        UiRecorder.fillRect(viewX.toFloat(), viewY.toFloat(), VIEW.toFloat(), VIEW.toFloat(), 0xFF1B1B1B.toInt())
        val hover = if (ScreenTheme.inside(mx, my, viewX, viewY, VIEW, VIEW)) pick(mx, my) else null
        for (s in visible()) {
            val h = S * 0.52f
            val ux = s.u[0] * h; val uy = s.u[1] * h; val vx = s.v[0] * h; val vy = s.v[1] * h
            val c = if (s.t === hover) shade(color, 1f) else shade(px[s.t.tex], s.light)
            UiRecorder.quad(s.sx - ux - vx, s.sy - uy - vy, s.sx + ux - vx, s.sy + uy - vy, s.sx + ux + vx, s.sy + uy + vy, s.sx - ux + vx, s.sy - uy + vy, c)
        }
        val pal = CrosshairEditorScreen.PALETTE
        for (k in pal.indices) {
            val sx = viewX + (k % 8) * (SW + 4)
            val sy = palY + (k / 8) * (SW + 2)
            if (pal[k] == color) UiRecorder.fillRect((sx - 1).toFloat(), (sy - 1).toFloat(), (SW + 2).toFloat(), (SW + 2).toFloat(), ScreenTheme.ACCENT)
            UiRecorder.fillRect(sx.toFloat(), sy.toFloat(), SW.toFloat(), SW.toFloat(), pal[k])
        }
        for (i in BUTTONS.indices) button(BUTTONS[i], btnX(i), btnY, btnW, btnH, mx, my, i == tool)
        button("Undo", sideX, palY, sideW, sideH, mx, my, false)
        button("Size $size", sideX, palY + SW + 2, sideW, sideH, mx, my, false)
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
        FishDiag.guard("CapeEditorScreen.2", "saving cape failed") { onSave(px) }
        Minecraft.getInstance().showScreen(parent)
    }
}
