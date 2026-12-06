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
        const val PANEL_W = 340
        const val PANEL_H = 230
        const val PAD = 12
        const val LIST_W = 140
        const val ROW_H = 18
        const val BTN_H = 18
    }

    private class Btn(val label: String, val x: Int, val y: Int, val w: Int, val accent: Boolean = false, val action: () -> Unit)

    private lateinit var search: EditBox
    private lateinit var nameBox: EditBox
    private var px = 0
    private var py = 0
    private var scroll = 0
    private var selected: OrderedWaypoints.Route? = OrderedWaypoints.active
    private var buttons = listOf<Btn>()

    private fun filtered() = OrderedWaypoints.routes.filter { search.value.isBlank() || it.name.contains(search.value, true) || it.area.contains(search.value, true) }
    private fun listTop() = py + 64
    private fun visibleRows() = (PANEL_H - 64 - PAD - BTN_H - 6) / ROW_H

    override fun init() {
        val vw = (width / UiScale.factor()).toInt()
        val vh = (height / UiScale.factor()).toInt()
        px = (vw - PANEL_W) / 2
        py = maxOf(8, (vh - PANEL_H) / 2)
        val oldSearch = if (::search.isInitialized) search.value else ""
        search = EditBox(font, px + PAD, py + 42, LIST_W, 16, Component.literal("Search"))
        search.value = oldSearch
        search.isFocused = true
        val rx = px + PAD * 2 + LIST_W
        nameBox = EditBox(font, rx, py + 64, PANEL_W - PAD * 3 - LIST_W, 16, Component.literal("Name"))
        nameBox.setMaxLength(48)
        nameBox.value = selected?.name ?: ""
        layoutButtons()
    }

    private fun layoutButtons() {
        val rx = px + PAD * 2 + LIST_W
        val rw = PANEL_W - PAD * 3 - LIST_W
        val half = (rw - 6) / 2
        val by = py + PANEL_H - PAD - BTN_H
        val list = mutableListOf(
            Btn("Import", px + PAD, by, (LIST_W - 6) / 2) { OrderedWaypoints.import(null); selected = OrderedWaypoints.active; syncName() },
            Btn("Record", px + PAD + (LIST_W - 6) / 2 + 6, by, (LIST_W - 6) / 2) { onClose(); OrderedWaypoints.startRecording(null) },
        )
        selected?.let { r ->
            val y0 = py + 132
            list += Btn(if (r === OrderedWaypoints.active) "Loaded" else "Load", rx, y0, half, accent = true) { OrderedWaypoints.select(r.name) }
            list += Btn("Export", rx + half + 6, y0, half) { OrderedWaypoints.select(r.name); OrderedWaypoints.export() }
            list += Btn(if (r.ordered) "Mode: Ordered" else "Mode: Free", rx, y0 + BTN_H + 6, half) { OrderedWaypoints.toggleFree(r) }
            list += Btn(if (r.area.isBlank()) "Tie To Area" else "Untie Area", rx + half + 6, y0 + BTN_H + 6, half) { OrderedWaypoints.toggleArea(r) }
            list += Btn("Delete", rx, by, rw) { OrderedWaypoints.delete(r.name); selected = null; syncName() }
        }
        buttons = list
    }

    private fun syncName() { nameBox.value = selected?.name ?: ""; layoutButtons() }

    private fun commitName() { selected?.let { if (nameBox.value != it.name) OrderedWaypoints.rename(it, nameBox.value.trim()) }; nameBox.value = selected?.name ?: "" }

    override fun mouseClicked(click: MouseButtonEvent, doubled: Boolean): Boolean {
        val mx = UiScale.vx(click.x())
        val my = UiScale.vx(click.y())
        buttons.firstOrNull { ScreenTheme.inside(mx, my, it.x, it.y, it.w, BTN_H) }?.let { it.action(); layoutButtons(); return true }
        val rows = filtered()
        if (ScreenTheme.inside(mx, my, px + PAD, listTop(), LIST_W, visibleRows() * ROW_H)) {
            val i = scroll + (my - listTop()) / ROW_H
            if (i in rows.indices) {
                commitName()
                selected = rows[i]
                if (doubled) OrderedWaypoints.select(rows[i].name)
                syncName()
            }
            return true
        }
        val nameHit = selected != null && ScreenTheme.inside(mx, my, nameBox.x, nameBox.y, nameBox.width, nameBox.height)
        if (!nameHit && nameBox.isFocused) commitName()
        nameBox.isFocused = nameHit
        search.isFocused = !nameHit
        return super.mouseClicked(click, doubled)
    }

    override fun mouseScrolled(mouseX: Double, mouseY: Double, dx: Double, dy: Double): Boolean {
        scroll = (scroll - dy.toInt()).coerceIn(0, maxOf(0, filtered().size - visibleRows()))
        return true
    }

    override fun keyPressed(input: KeyEvent): Boolean {
        if (input.key() == GLFW.GLFW_KEY_ESCAPE) return super.keyPressed(input)
        val box = if (nameBox.isFocused) nameBox else search
        if (box === nameBox && (input.key() == GLFW.GLFW_KEY_ENTER || input.key() == GLFW.GLFW_KEY_KP_ENTER)) { commitName(); nameBox.isFocused = false; search.isFocused = true; return true }
        if (box.keyPressed(input)) { if (box === search) scroll = 0; return true }
        return super.keyPressed(input)
    }

    override fun charTyped(input: CharacterEvent): Boolean {
        val box = if (nameBox.isFocused) nameBox else search
        box.charTyped(input)
        if (box === search) scroll = 0
        return true
    }

    override fun onClose() { commitName(); super.onClose() }

    override fun extractRenderState(ctx: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, delta: Float) {
        try { renderPanel(UiScale.vx(mouseX), UiScale.vx(mouseY)) } catch (e: Exception) { FishDiag.fail("RouteBrowserScreen.1", "route browser render failed", e) }
        super.extractRenderState(ctx, mouseX, mouseY, delta)
    }

    private fun renderPanel(mx: Int, my: Int) {
        UiRecorder.clear()
        val vw = width / UiScale.factor()
        val vh = height / UiScale.factor()
        UiRecorder.fillRect(0f, 0f, vw, vh, SCRIM)
        UiRecorder.dropShadow(px.toFloat(), py.toFloat(), PANEL_W.toFloat(), PANEL_H.toFloat(), 10f, 16f, 0x70000000)
        ScreenTheme.nPanel(px, py, px + PANEL_W, py + PANEL_H, 10, BG, BORDER)
        UiRecorder.fillRect((px + 10).toFloat(), py.toFloat(), (PANEL_W - 20).toFloat(), 2f, ScreenTheme.ACCENT)
        UiRecorder.textBold("Waypoint Routes", (px + PAD).toFloat(), (py + 12).toFloat(), 9f, ScreenTheme.TEXT_COLOR)
        UiRecorder.text("Double-click loads · Import reads your clipboard", (px + PAD).toFloat(), (py + 25).toFloat(), 6.5f, ScreenTheme.SUBTEXT_COLOR)

        ScreenTheme.nTextField(search, search.isFocused, search.x, search.y, search.width, search.height)
        if (search.value.isEmpty()) UiRecorder.text("Search routes or areas", (search.x + 3).toFloat(), search.y + 4.5f, 7f, 0xFF626262.toInt())

        val rows = filtered()
        scroll = scroll.coerceIn(0, maxOf(0, rows.size - visibleRows()))
        if (rows.isEmpty()) UiRecorder.text(if (OrderedWaypoints.routes.isEmpty()) "No routes yet" else "No matches", (px + PAD + 4).toFloat(), (listTop() + 5).toFloat(), 7f, ScreenTheme.SUBTEXT_COLOR)
        rows.drop(scroll).take(visibleRows()).forEachIndexed { n, r ->
            val y = listTop() + n * ROW_H
            val hov = ScreenTheme.inside(mx, my, px + PAD, y, LIST_W, ROW_H - 2)
            ScreenTheme.nRoundedRect(px + PAD, y, LIST_W, ROW_H - 2, 4, if (r === selected) 0x40FFFFFF else if (hov) CARD_HOVER else CARD)
            if (r === OrderedWaypoints.active) UiRecorder.disc((px + PAD + 6).toFloat(), (y + 8).toFloat(), 2.5f, ScreenTheme.ACCENT)
            UiRecorder.text(fit(r.name, LIST_W - 40, 7f), (px + PAD + 12).toFloat(), (y + 4.5f), 7f, ScreenTheme.TEXT_COLOR)
            val c = "${r.points.size}"
            UiRecorder.text(c, px + PAD + LIST_W - 5 - UiRecorder.textWidth(c, 6.5f), y + 5f, 6.5f, ScreenTheme.SUBTEXT_COLOR)
        }

        val rx = px + PAD * 2 + LIST_W
        val rw = PANEL_W - PAD * 3 - LIST_W
        ScreenTheme.nRect(rx - PAD / 2, py + 42, 1, PANEL_H - 42 - PAD, BORDER)
        val r = selected
        if (r == null) {
            UiRecorder.text("Select a route", rx.toFloat(), (py + 46).toFloat(), 7.5f, ScreenTheme.SUBTEXT_COLOR)
        } else {
            UiRecorder.text("Name", rx.toFloat(), (py + 50).toFloat(), 6.5f, ScreenTheme.SUBTEXT_COLOR)
            ScreenTheme.nTextField(nameBox, nameBox.isFocused, nameBox.x, nameBox.y, nameBox.width, nameBox.height)
            val info = listOf(
                "Points" to "${r.points.size}",
                "Area" to r.area.ifBlank { "Anywhere" },
                "Mode" to if (r.ordered) "Ordered" else "Free",
            )
            info.forEachIndexed { i, (k, v) ->
                val y = py + 88 + i * 13
                UiRecorder.text(k, rx.toFloat(), y.toFloat(), 7f, ScreenTheme.SUBTEXT_COLOR)
                UiRecorder.text(fit(v, rw - 50, 7f), (rx + 50).toFloat(), y.toFloat(), 7f, ScreenTheme.TEXT_COLOR)
            }
        }

        for (b in buttons) {
            val hov = ScreenTheme.inside(mx, my, b.x, b.y, b.w, BTN_H)
            if (b.accent) ScreenTheme.nRoundedRect(b.x, b.y, b.w, BTN_H, BTN_H / 2, if (hov) ScreenTheme.ACCENT_HOVER else ScreenTheme.ACCENT)
            else ScreenTheme.nRoundedRectRing(b.x, b.y, b.w, BTN_H, BTN_H / 2, 1, if (hov) CARD_HOVER else CARD, BORDER)
            val col = if (b.accent) ScreenTheme.onAccent() else if (hov) ScreenTheme.TEXT_COLOR else ScreenTheme.SUBTEXT_COLOR
            UiRecorder.textBold(b.label, b.x + b.w / 2f - UiRecorder.textWidth(b.label, 7f) / 2f, b.y + (BTN_H - 7f) / 2f, 7f, col)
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
