package fishmod.features.mining

import fishmod.compat.GLFW
import fishmod.features.HasUiOverlay
import fishmod.features.ScreenTheme
import fishmod.utils.debug.FishDiag
import fishmod.utils.rendering.UiRecorder
import fishmod.utils.rendering.UiRenderer
import fishmod.utils.rendering.UiScale
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.components.EditBox
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.input.CharacterEvent
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.input.MouseButtonEvent
import net.minecraft.network.chat.Component

class RouteBrowserScreen : Screen(Component.literal("Waypoint Routes")), HasUiOverlay {
    private companion object {
        const val SCRIM = 0x99000000.toInt()
        const val BG = 0xFF151515.toInt()
        const val BORDER = 0xFF2D2D2D.toInt()
        const val CARD = 0xFF1C1C1C.toInt()
        const val CARD_HOVER = 0xFF232323.toInt()
        const val DEL_HOVER = 0xFFFF5555.toInt()
        const val PANEL_W = 560
        const val PANEL_H = 420
        const val PAD = 12
        const val LIST_W = 210
        const val ROW_H = 24
        const val PROW_H = 22
        const val BTN_H = 22
        const val DEL_W = 34
    }

    private class Btn(val label: String, val x: Int, val y: Int, val w: Int, val accent: Boolean = false, val action: () -> Unit)

    private lateinit var search: EditBox
    private lateinit var nameBox: EditBox
    private lateinit var pointBox: EditBox
    private var px = 0
    private var py = 0
    private var scroll = 0
    private var pScroll = 0
    private var selected: OrderedWaypoints.Route? = OrderedWaypoints.active
    private var point = -1
    private var buttons = listOf<Btn>()

    private fun filtered() = OrderedWaypoints.routes.filter { search.value.isBlank() || it.name.contains(search.value, true) || it.area.contains(search.value, true) }
    private fun listTop() = py + 70
    private fun visibleRows() = (PANEL_H - 70 - PAD - BTN_H - 6) / ROW_H
    private fun rx() = px + PAD * 2 + LIST_W
    private fun rw() = PANEL_W - PAD * 3 - LIST_W
    private fun bottomY() = py + PANEL_H - PAD - BTN_H
    private fun pTop() = py + 208
    private fun pRows() = (bottomY() - 28 - pTop()) / PROW_H
    private fun boxes() = listOf(search, nameBox, pointBox)
    private fun focused() = boxes().firstOrNull { it.isFocused } ?: search

    override fun init() {
        val vw = (width / UiScale.factor()).toInt()
        val vh = (height / UiScale.factor()).toInt()
        px = (vw - PANEL_W) / 2
        py = maxOf(8, (vh - PANEL_H) / 2)
        val oldSearch = if (::search.isInitialized) search.value else ""
        search = EditBox(font, px + PAD, py + 44, LIST_W, 20, Component.literal("Search"))
        search.value = oldSearch
        search.isFocused = true
        nameBox = EditBox(font, rx(), py + 62, rw(), 20, Component.literal("Name"))
        nameBox.setMaxLength(48)
        pointBox = EditBox(font, rx(), bottomY() - 28, rw(), 20, Component.literal("Point name"))
        pointBox.setMaxLength(48)
        sync()
    }

    private fun layoutButtons() {
        val half = (rw() - 6) / 2
        val list = mutableListOf(
            Btn("Import", px + PAD, bottomY(), (LIST_W - 6) / 2) { OrderedWaypoints.import(null); selected = OrderedWaypoints.active; point = -1; sync() },
            if (OrderedWaypoints.recording) Btn("Stop Recording", px + PAD + (LIST_W - 6) / 2 + 6, bottomY(), (LIST_W - 6) / 2, accent = true) { OrderedWaypoints.stopRecording(); selected = OrderedWaypoints.active; sync() }
            else Btn("Record", px + PAD + (LIST_W - 6) / 2 + 6, bottomY(), (LIST_W - 6) / 2) { onClose(); OrderedWaypoints.startRecording(null) },
        )
        selected?.let { r ->
            val y0 = py + 104
            list += Btn(if (r === OrderedWaypoints.active) "Loaded" else "Load", rx(), y0, half, accent = true) { OrderedWaypoints.select(r.name) }
            list += Btn("Export", rx() + half + 6, y0, half) { OrderedWaypoints.select(r.name); OrderedWaypoints.export() }
            list += Btn(if (r.ordered) "Mode: Ordered" else "Mode: Free", rx(), y0 + BTN_H + 6, half) { OrderedWaypoints.toggleFree(r) }
            list += Btn(if (r.area.isBlank()) "Tie To Area" else "Untie Area", rx() + half + 6, y0 + BTN_H + 6, half) { OrderedWaypoints.toggleArea(r) }
            list += Btn(if (r.noLoop) "End: One-way" else "End: Loops", rx(), y0 + (BTN_H + 6) * 2, half) { OrderedWaypoints.toggleLoop(r) }
            list += Btn("Restart", rx() + half + 6, y0 + (BTN_H + 6) * 2, half) { if (r === OrderedWaypoints.active) OrderedWaypoints.index = 0 }
            list += Btn("Delete Route", rx(), bottomY(), rw()) { OrderedWaypoints.delete(r.name); selected = null; point = -1; sync() }
        }
        buttons = list
    }

    private fun sync() {
        nameBox.value = selected?.name ?: ""
        pointBox.value = selected?.takeIf { point >= 0 }?.nameAt(point) ?: ""
        layoutButtons()
    }

    private fun commit() {
        val r = selected ?: return
        if (nameBox.value != r.name) OrderedWaypoints.rename(r, nameBox.value.trim())
        if (point in r.points.indices && pointBox.value.trim() != r.nameAt(point)) OrderedWaypoints.setName(r, point, pointBox.value)
        sync()
    }

    private fun focus(box: EditBox) { boxes().forEach { it.isFocused = it === box } }

    override fun mouseClicked(click: MouseButtonEvent, doubled: Boolean): Boolean {
        val mx = UiScale.vx(click.x())
        val my = UiScale.vx(click.y())
        buttons.firstOrNull { ScreenTheme.inside(mx, my, it.x, it.y, it.w, BTN_H) }?.let { commit(); it.action(); layoutButtons(); return true }
        val rows = filtered()
        if (ScreenTheme.inside(mx, my, px + PAD, listTop(), LIST_W, visibleRows() * ROW_H)) {
            val i = scroll + (my - listTop()) / ROW_H
            if (i in rows.indices) {
                commit()
                if (selected !== rows[i]) { point = -1; pScroll = 0 }
                selected = rows[i]
                if (doubled) OrderedWaypoints.select(rows[i].name)
                sync()
            }
            return true
        }
        val r = selected
        if (r != null && ScreenTheme.inside(mx, my, rx(), pTop(), rw(), pRows() * PROW_H)) {
            val i = pScroll + (my - pTop()) / PROW_H
            if (i in r.points.indices) {
                commit()
                if (mx >= rx() + rw() - DEL_W) {
                    OrderedWaypoints.removePoint(r, i)
                    point = if (point == i) -1 else if (point > i) point - 1 else point
                } else {
                    point = i
                    if (doubled) OrderedWaypoints.goTo(r, i)
                    focus(pointBox)
                }
                sync()
            }
            return true
        }
        val hit = boxes().firstOrNull { b -> (b === search || r != null) && (b !== pointBox || point >= 0) && ScreenTheme.inside(mx, my, b.x, b.y, b.width, b.height) }
        if (hit !== focused()) commit()
        focus(hit ?: search)
        return super.mouseClicked(click, doubled)
    }

    override fun mouseScrolled(mouseX: Double, mouseY: Double, dx: Double, dy: Double): Boolean {
        if (UiScale.vx(mouseX) >= rx()) {
            val n = selected?.points?.size ?: 0
            pScroll = (pScroll - dy.toInt()).coerceIn(0, maxOf(0, n - pRows()))
        } else scroll = (scroll - dy.toInt()).coerceIn(0, maxOf(0, filtered().size - visibleRows()))
        return true
    }

    override fun keyPressed(input: KeyEvent): Boolean {
        if (input.key() == GLFW.GLFW_KEY_ESCAPE) return super.keyPressed(input)
        val box = focused()
        if (box !== search && (input.key() == GLFW.GLFW_KEY_ENTER || input.key() == GLFW.GLFW_KEY_KP_ENTER)) { commit(); focus(search); return true }
        if (box.keyPressed(input)) { if (box === search) scroll = 0; return true }
        return super.keyPressed(input)
    }

    override fun charTyped(input: CharacterEvent): Boolean {
        val box = focused()
        box.charTyped(input)
        if (box === search) scroll = 0
        return true
    }

    override fun onClose() { commit(); super.onClose() }

    override fun extractRenderState(ctx: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, delta: Float) {
        try { renderPanel(UiScale.vx(mouseX), UiScale.vx(mouseY)) } catch (e: Exception) { FishDiag.fail("RouteBrowserScreen.1", "route browser render failed", e) }
        super.extractRenderState(ctx, mouseX, mouseY, delta)
    }

    private fun field(b: EditBox, hint: String) {
        ScreenTheme.nTextField(b, b.isFocused, b.x, b.y, b.width, b.height)
        if (b.value.isEmpty()) UiRecorder.text(hint, (b.x + 3).toFloat(), b.y + 6f, 8.5f, 0xFF626262.toInt())
    }

    private fun renderPanel(mx: Int, my: Int) {
        UiRecorder.clear()
        val vw = width / UiScale.factor()
        val vh = height / UiScale.factor()
        UiRecorder.fillRect(0f, 0f, vw, vh, SCRIM)
        UiRecorder.dropShadow(px.toFloat(), py.toFloat(), PANEL_W.toFloat(), PANEL_H.toFloat(), 10f, 16f, 0x70000000)
        ScreenTheme.nPanel(px, py, px + PANEL_W, py + PANEL_H, 10, BG, BORDER)
        UiRecorder.fillRect((px + 10).toFloat(), py.toFloat(), (PANEL_W - 20).toFloat(), 2f, ScreenTheme.ACCENT)
        UiRecorder.textBold("Waypoint Routes", (px + PAD).toFloat(), (py + 12).toFloat(), 11f, ScreenTheme.TEXT_COLOR)
        UiRecorder.text("Double-click a route to load it, a point to go to it · Import reads your clipboard", (px + PAD).toFloat(), (py + 27).toFloat(), 8f, ScreenTheme.SUBTEXT_COLOR)

        field(search, "Search routes or areas")

        val rows = filtered()
        scroll = scroll.coerceIn(0, maxOf(0, rows.size - visibleRows()))
        if (rows.isEmpty()) UiRecorder.text(if (OrderedWaypoints.routes.isEmpty()) "No routes yet" else "No matches", (px + PAD + 4).toFloat(), (listTop() + 6).toFloat(), 9f, ScreenTheme.SUBTEXT_COLOR)
        rows.drop(scroll).take(visibleRows()).forEachIndexed { n, r ->
            val y = listTop() + n * ROW_H
            val hov = ScreenTheme.inside(mx, my, px + PAD, y, LIST_W, ROW_H - 2)
            ScreenTheme.nRoundedRect(px + PAD, y, LIST_W, ROW_H - 2, 4, if (r === selected) 0x40FFFFFF else if (hov) CARD_HOVER else CARD)
            if (r === OrderedWaypoints.active) UiRecorder.disc((px + PAD + 6).toFloat(), (y + 11).toFloat(), 3f, ScreenTheme.ACCENT)
            UiRecorder.text(fit(r.name, LIST_W - 40, 9f), (px + PAD + if (r === OrderedWaypoints.active) 14 else 6).toFloat(), y + 7f, 9f, ScreenTheme.TEXT_COLOR)
            val c = "${r.points.size}"
            UiRecorder.text(c, px + PAD + LIST_W - 5 - UiRecorder.textWidth(c, 8f), y + 7.5f, 8f, ScreenTheme.SUBTEXT_COLOR)
        }

        val rx = rx()
        val rw = rw()
        ScreenTheme.nRect(rx - PAD / 2, py + 42, 1, PANEL_H - 42 - PAD, BORDER)
        val r = selected
        if (r == null) {
            UiRecorder.text("Select a route", rx.toFloat(), (py + 50).toFloat(), 9f, ScreenTheme.SUBTEXT_COLOR)
        } else {
            UiRecorder.text("Name", rx.toFloat(), (py + 50).toFloat(), 8f, ScreenTheme.SUBTEXT_COLOR)
            field(nameBox, "Route name")
            val info = "${r.points.size} points · ${r.area.ifBlank { "Anywhere" }} · ${if (r.ordered) "Ordered" else "Free"} · ${if (r.noLoop) "One-way" else "Loop"}${if (r === OrderedWaypoints.active && OrderedWaypoints.finished) " · Finished" else ""}"
            UiRecorder.text(fit(info, rw, 8.5f), rx.toFloat(), (py + 88).toFloat(), 8.5f, ScreenTheme.SUBTEXT_COLOR)

            UiRecorder.textBold("Points", rx.toFloat(), (pTop() - 14).toFloat(), 9f, ScreenTheme.TEXT_COLOR)
            pScroll = pScroll.coerceIn(0, maxOf(0, r.points.size - pRows()))
            if (r.points.isEmpty()) UiRecorder.text("No points", (rx + 4).toFloat(), (pTop() + 6).toFloat(), 9f, ScreenTheme.SUBTEXT_COLOR)
            val current = if (r === OrderedWaypoints.active && r.ordered) OrderedWaypoints.index else -1
            for (i in pScroll until minOf(r.points.size, pScroll + pRows())) {
                val y = pTop() + (i - pScroll) * PROW_H
                val p = r.points[i]
                val hov = ScreenTheme.inside(mx, my, rx, y, rw - DEL_W, PROW_H - 2)
                ScreenTheme.nRoundedRect(rx, y, rw, PROW_H - 2, 3, if (i == point) 0x40FFFFFF else if (hov) CARD_HOVER else CARD)
                val numCol = if (i == current) ScreenTheme.ACCENT else ScreenTheme.SUBTEXT_COLOR
                UiRecorder.textBold("${i + 1}", (rx + 4).toFloat(), y + 6.5f, 8.5f, numCol)
                val coords = "${p[0]}, ${p[1]}, ${p[2]}"
                UiRecorder.text(coords, (rx + 26).toFloat(), y + 6.5f, 8.5f, ScreenTheme.TEXT_COLOR)
                val nm = r.nameAt(i)
                if (nm.isNotEmpty()) UiRecorder.text(fit(nm, rw - DEL_W - 138, 8.5f), (rx + 130).toFloat(), y + 6.5f, 8.5f, ScreenTheme.SUBTEXT_COLOR)
                val dHov = ScreenTheme.inside(mx, my, rx + rw - DEL_W, y, DEL_W, PROW_H - 2)
                UiRecorder.textBold("Del", rx + rw - DEL_W / 2f - UiRecorder.textWidth("Del", 8.5f) / 2f, y + 6.5f, 8.5f, if (dHov) DEL_HOVER else ScreenTheme.SUBTEXT_COLOR)
            }
            if (point in r.points.indices) field(pointBox, "Name for point ${point + 1} (shown above it)")
            else UiRecorder.text("Click a point to name it", rx.toFloat(), pointBox.y + 6f, 8.5f, 0xFF626262.toInt())
        }

        for (b in buttons) {
            val hov = ScreenTheme.inside(mx, my, b.x, b.y, b.w, BTN_H)
            if (b.accent) ScreenTheme.nRoundedRect(b.x, b.y, b.w, BTN_H, BTN_H / 2, if (hov) ScreenTheme.ACCENT_HOVER else ScreenTheme.ACCENT)
            else ScreenTheme.nRoundedRectRing(b.x, b.y, b.w, BTN_H, BTN_H / 2, 1, if (hov) CARD_HOVER else CARD, BORDER)
            val col = if (b.accent) ScreenTheme.onAccent() else if (hov) ScreenTheme.TEXT_COLOR else ScreenTheme.SUBTEXT_COLOR
            UiRecorder.textBold(b.label, b.x + b.w / 2f - UiRecorder.textWidth(b.label, 8.5f) / 2f, b.y + (BTN_H - 8.5f) / 2f, 8.5f, col)
        }
    }

    private fun fit(s: String, maxW: Int, size: Float): String {
        if (UiRecorder.textWidth(s, size) <= maxW) return s
        val n = fishmod.utils.rendering.TextFit.prefixLength(s, "...", maxW.toFloat(), 0) { UiRecorder.textWidth(it, size) }
        return s.substring(0, n.coerceIn(0, s.length)) + "..."
    }

    override fun paintUiOverlay() { UiRenderer.paint(width, height, UiScale.factor()) }

    override fun isPauseScreen() = false
}
