package fishmod.features

import fishmod.utils.debug.BoardReport
import fishmod.utils.rendering.UiRecorder
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.Font
import net.minecraft.client.gui.components.EditBox
import net.minecraft.client.input.CharacterEvent
import net.minecraft.client.input.KeyEvent
import net.minecraft.network.chat.Component
import fishmod.compat.GLFW

class ReportPage(private val font: Font) {

    companion object {
        private const val OK = 0xFF5FD18A.toInt()
        private const val FIELD_H = 26
    }

    private var bug = true
    private var otherDetails: EditBox? = null
    var browse = false
        set(v) { if (v != field) { if (field) unpick() else focused = -1; val t = details; details = otherDetails; otherDetails = t }; field = v }
    private var tab = 0
    private var tabScroll = 0
    private var tabMax = 0
    private var stripY = 0
    private var picked: BoardBrowse.Card? = null
    private var scroll = 0
    private var maxScroll = 0
    private var title: EditBox? = null
    private var details: EditBox? = null
    var focused = -1
    @Volatile private var status = ""
    @Volatile private var statusOk = false
    @Volatile private var sending = false

    private val rects = HashMap<String, IntArray>()

    private fun field(old: EditBox?, max: Int, x: Int, y: Int, w: Int): EditBox {
        val f = old ?: EditBox(font, x, y, w, FIELD_H, Component.empty()).also { it.setMaxLength(max); it.setBordered(false) }
        f.setX(x); f.setY(y); f.setWidth(w)
        return f
    }

    fun render(x: Int, y0: Int, w: Int, h: Int, mx: Int, my: Int) {
        rects.clear()
        val inner = w
        val bottom = y0 + h - 6
        var y = y0
        if (browse) return renderBoard(x, y, inner, bottom, mx, my)
        val lw = Math.max(150, inner * 3 / 10)
        UiRecorder.text("What kind of report?", x.toFloat(), y.toFloat(), 10f, ScreenTheme.SUBTEXT_COLOR)
        var ly = y + 18
        option("bug", "Bug", "Something broke or acts wrong", x, ly, lw, bug, mx, my)
        ly += 50
        option("feat", "Feature Request", "Something new you'd like", x, ly, lw, !bug, mx, my)
        val note = if (bug) "Sends mod/MC version, area and recent FishMod errors. No name or IP." else "Sends mod/MC version and area. No name or IP."
        val noteLines = lines(note, lw)
        var ny = bottom - noteLines.size * 12
        for (l in noteLines) { UiRecorder.text(l, x.toFloat(), ny.toFloat(), 8.8f, ScreenTheme.SUBTEXT_COLOR); ny += 12 }
        val tips = listOf("Where you were (floor, island)", "What you did right before", "What you expected instead")
        val th = 26 + tips.size * 14
        val ty = bottom - noteLines.size * 12 - 10 - th
        if (ty > ly + 54) {
            ScreenTheme.nRoundedRectRing(x, ty, lw, th, 7, 1, ScreenTheme.ink(0x0C), ScreenTheme.ink(0x33))
            UiRecorder.text(if (bug) "Good bug reports have" else "Good requests have", (x + 10).toFloat(), (ty + 8).toFloat(), 9.6f, ScreenTheme.TEXT_COLOR)
            for ((i, t) in tips.withIndex()) UiRecorder.text(fit("• $t", lw - 20, 9f), (x + 10).toFloat(), (ty + 24 + i * 14).toFloat(), 9f, ScreenTheme.SUBTEXT_COLOR)
        }
        val rx = x + lw + 14
        val rw = inner - lw - 14
        title = field(title, 80, rx, y, rw).also { box("title", it, rx, y, rw, FIELD_H + 6, focused == 0, if (bug) "What broke?" else "What should it do?") }
        y += FIELD_H + 6 + 8
        val dh = Math.max(FIELD_H + 6, bottom - 36 - y)
        details = field(details, 500, rx, y, rw).also { box("details", it, rx, y, rw, dh, focused == 1, if (bug) "Where, when, what you expected" else "Any details") }
        y += dh + 8
        if (status.isNotEmpty()) UiRecorder.text(status, rx.toFloat(), (y + 9).toFloat(), 9f, if (statusOk) OK else ScreenTheme.DANGER)
        pill("send", if (sending) "Sending…" else "Send", rx + rw - 110, y, 110, 28, true, mx, my)
    }

    private fun option(id: String, label: String, sub: String, x: Int, y: Int, w: Int, on: Boolean, mx: Int, my: Int) {
        val hov = inside(mx, my, intArrayOf(x, y, w, 42))
        ScreenTheme.nRoundedRectRing(x, y, w, 42, 8, 1, if (on) ScreenTheme.ink(0x1C) else ScreenTheme.ink(0x0C), if (on || hov) ScreenTheme.ACCENT else ScreenTheme.ink(0x33))
        UiRecorder.text(label, (x + 10).toFloat(), (y + 8).toFloat(), 10.4f, if (on) ScreenTheme.ACCENT else ScreenTheme.TEXT_COLOR)
        UiRecorder.text(fit(sub, w - 20, 9f), (x + 10).toFloat(), (y + 24).toFloat(), 9f, ScreenTheme.SUBTEXT_COLOR)
        rects[id] = intArrayOf(x, y, w, 42)
    }

    private fun lines(s: String, w: Int): List<String> {
        val st = wrapLines(s, w)
        return st.indices.map { s.substring(st[it], if (it + 1 < st.size) st[it + 1] else s.length).trim() }
    }

    private fun renderBoard(x: Int, y0: Int, w: Int, bottom: Int, mx: Int, my: Int) {
        BoardBrowse.load()
        stripY = y0
        val tabs = listOf(0 to "Upcoming") + BoardBrowse.releases.map { it.id to it.version }
        val widths = tabs.map { UiRecorder.textWidth(it.second, 10f).toInt() + 24 }
        tabMax = Math.max(0, widths.sumOf { it + 6 } - 6 - w)
        tabScroll = tabScroll.coerceIn(0, tabMax)
        var tx = x - tabScroll
        UiRecorder.pushScissor(x.toFloat(), (y0 - 1).toFloat(), w.toFloat(), 28f)
        for ((i, t) in tabs.withIndex()) {
            val tw = widths[i]
            if (tx + tw > x && tx < x + w) pill("tab${t.first}", t.second, tx, y0, tw, 26, tab == t.first, mx, my)
            tx += tw + 6
        }
        UiRecorder.popScissor()
        val rel = BoardBrowse.releases.firstOrNull { it.id == tab }
        if (rel == null) tab = 0 else BoardBrowse.loadRelease(rel.id)
        val sub = if (rel == null) "Planned and in testing. Vote for what you want next, click one to add info."
            else "Released " + java.text.SimpleDateFormat("MMM d, yyyy").format(java.util.Date(rel.publishedAt)) + (if (rel.notes.isNotBlank()) "  ·  " + rel.notes else "")
        UiRecorder.text(fit(sub, w, 9.4f), x.toFloat(), (y0 + 34).toFloat(), 9.4f, ScreenTheme.SUBTEXT_COLOR)
        val top = y0 + 52
        val p = picked.takeIf { rel == null }
        val listBottom = if (p != null) bottom - 108 else bottom
        val rowH = 18
        val all = if (rel == null) BoardBrowse.cards else BoardBrowse.releaseItems[rel.id] ?: emptyList()
        val msg = BoardBrowse.status.ifEmpty { if (rel != null && !BoardBrowse.releaseItems.containsKey(rel.id)) "Loading…" else "" }
        val groups = if (rel == null) listOf("Testing" to all.filter { it.status == "testing" }, "In progress" to all.filter { it.status == "in_progress" },
                "Planned" to all.filter { !it.bug && it.status != "testing" && it.status != "in_progress" }, "Known bugs" to all.filter { it.bug && it.status != "testing" && it.status != "in_progress" })
            else listOf("Added" to all.filter { !it.bug }, "Fixed" to all.filter { it.bug })
        val shown = groups.filter { it.second.isNotEmpty() }
        val head = if (msg.isNotEmpty()) 16 else 0
        maxScroll = Math.max(0, head + shown.sumOf { 26 + it.second.size * rowH } - (listBottom - top))
        scroll = scroll.coerceIn(0, maxScroll)
        UiRecorder.pushScissor(x.toFloat(), top.toFloat(), w.toFloat(), (listBottom - top).toFloat())
        if (head > 0) UiRecorder.text(msg, x.toFloat(), (top - scroll).toFloat(), 9f, ScreenTheme.SUBTEXT_COLOR)
        var y = top - scroll + head
        for ((name, list) in shown) {
            UiRecorder.text(name, x.toFloat(), (y + 4).toFloat(), 11f, ScreenTheme.ACCENT)
            y += 26
            for (c in list) {
                if (y + rowH >= top && y <= listBottom) {
                    val sel = c === p
                    val hov = rel == null && inside(mx, my, intArrayOf(x, y, w, rowH))
                    val vw = if (rel == null && !c.bug) 54 else 0
                    UiRecorder.text("•", (x + 6).toFloat(), (y + 3).toFloat(), 10f, if (c.bug) ScreenTheme.DANGER else ScreenTheme.SUBTEXT_COLOR)
                    UiRecorder.text(fit(c.title, w - vw - 30, 10f), (x + 18).toFloat(), (y + 3).toFloat(), 10f, if (sel || hov) ScreenTheme.ACCENT else ScreenTheme.TEXT_COLOR)
                    if (vw > 0) {
                        val vl = "▲ " + c.votes
                        val vr = intArrayOf(x + w - vw, y, vw, rowH)
                        UiRecorder.text(vl, (x + w - 6 - UiRecorder.textWidth(vl, 9.6f)), (y + 3).toFloat(), 9.6f, if (c.voted || inside(mx, my, vr)) ScreenTheme.ACCENT else ScreenTheme.SUBTEXT_COLOR)
                        rects["v${c.id}"] = vr
                    }
                    rects["c${c.id}"] = intArrayOf(x, y, w, rowH)
                }
                y += rowH
            }
        }
        UiRecorder.popScissor()
        if (p == null) return
        var by = listBottom + 8
        UiRecorder.text(fit("Add info to: " + p.title, w, 9.6f), x.toFloat(), by.toFloat(), 9.6f, ScreenTheme.TEXT_COLOR)
        by += 15
        details = field(details, 500, x, by, w).also { box("details", it, x, by, w, 46, focused == 1, "What else should RedFish know?") }
        by += 54
        if (status.isNotEmpty()) UiRecorder.text(status, x.toFloat(), (by + 8).toFloat(), 9f, if (statusOk) OK else ScreenTheme.DANGER)
        pill("send", if (sending) "Sending…" else "Send", x + w - 110, by, 110, 26, true, mx, my)
        pill("cancel", "Cancel", x + w - 228, by, 110, 26, false, mx, my)
    }

    private fun unpick() {
        if ((details?.value?.length ?: 0) <= 1) details?.value = ""
        picked = null
        focused = -1
    }

    private fun statusName(s: String) = when (s) { "testing" -> "Testing"; "in_progress" -> "In progress"; else -> "Planned" }

    private fun fit(s: String, maxW: Int, size: Float): String {
        if (UiRecorder.textWidth(s, size) <= maxW) return s
        var n = s.length
        while (n > 0 && UiRecorder.textWidth(s.substring(0, n) + "...", size) > maxW) n--
        return s.substring(0, n) + "..."
    }

    fun scroll(amount: Double, my: Int, sideways: Boolean): Boolean {
        if (!browse) return false
        if (sideways || (my >= stripY && my <= stripY + 28)) { tabScroll = (tabScroll - (amount * 30).toInt()).coerceIn(0, tabMax); return true }
        scroll = (scroll - (amount * 20).toInt()).coerceIn(0, maxScroll)
        return true
    }

    private fun box(id: String, f: EditBox, x: Int, y: Int, w: Int, bh: Int, active: Boolean, hint: String) {
        f.setFocused(active)
        ScreenTheme.nRoundedRectRing(x, y, w, bh, 7, 1, ScreenTheme.ink(0x0C), if (active) ScreenTheme.ACCENT else ScreenTheme.ink(0x33))
        val cy = if (bh > FIELD_H + 6) y + 3 else y + (bh - FIELD_H) / 2
        if (f.value.isEmpty() && !active) UiRecorder.text(hint, (x + 6).toFloat(), cy + (FIELD_H - 10f) / 2f, 10f, ScreenTheme.SUBTEXT_COLOR)
        else if (bh > FIELD_H + 6) wrapped(f, x + 8, y + 6, w - 16, bh - 12, active)
        else FishModScreen.nvgTextFieldContent(f, x + 2, cy, w - 2, FIELD_H, 10f)
        rects[id] = intArrayOf(x, y, w, bh)
    }

    private fun wrapLines(s: String, maxW: Int): List<Int> {
        val starts = arrayListOf(0)
        var start = 0
        var lastSpace = -1
        var i = 0
        while (i < s.length) {
            if (s[i] == ' ') lastSpace = i
            if (i > start && UiRecorder.textWidth(s.substring(start, i + 1), 10f) > maxW) {
                start = if (lastSpace > start) lastSpace + 1 else i
                starts.add(start)
                lastSpace = -1
                i = start
                continue
            }
            i++
        }
        return starts
    }

    private fun wrapped(f: EditBox, x: Int, y: Int, w: Int, h: Int, active: Boolean) {
        val s = f.value
        val starts = wrapLines(s, w)
        val lh = 13
        val cur = Math.min(f.cursorPosition, s.length)
        val curLine = starts.indexOfLast { it <= cur }
        val first = Math.max(0, curLine - h / lh + 1)
        UiRecorder.pushScissor(x.toFloat(), y.toFloat(), w.toFloat(), h.toFloat())
        for (n in first until starts.size) {
            val ly = y + (n - first) * lh
            if (ly > y + h) break
            UiRecorder.text(s.substring(starts[n], if (n + 1 < starts.size) starts[n + 1] else s.length), x.toFloat(), ly.toFloat(), 10f, ScreenTheme.TEXT_COLOR)
        }
        if (active) {
            val cx = x + UiRecorder.textWidth(s.substring(starts[curLine], cur), 10f)
            UiRecorder.fillRect(cx, (y + (curLine - first) * lh - 1).toFloat(), 1f, 12f, ScreenTheme.TEXT_COLOR)
        }
        UiRecorder.popScissor()
    }

    private fun pill(id: String, label: String, x: Int, y: Int, w: Int, h: Int, filled: Boolean, mx: Int, my: Int) {
        val hov = inside(mx, my, intArrayOf(x, y, w, h))
        val bg = if (hov) ScreenTheme.ACCENT_HOVER else ScreenTheme.ACCENT
        if (filled) ScreenTheme.nRoundedRect(x, y, w, h, h / 2, bg)
        else ScreenTheme.nRoundedRectRing(x, y, w, h, h / 2, 1, ScreenTheme.ink(0x0C), if (hov) ScreenTheme.ACCENT_HOVER else ScreenTheme.ink(0x33))
        val s = 10f
        UiRecorder.text(label, x + w / 2f - UiRecorder.textWidth(label, s) / 2f, y + (h - s) / 2f, s, if (filled) ScreenTheme.textOn(bg) else ScreenTheme.TEXT_COLOR)
        rects[id] = intArrayOf(x, y, w, h)
    }

    private fun inside(mx: Int, my: Int, r: IntArray?): Boolean =
        r != null && mx >= r[0] && mx <= r[0] + r[2] && my >= r[1] && my <= r[1] + r[3]

    private fun send() {
        if (sending) return
        sending = true
        status = ""
        val p = picked.takeIf { browse }
        val kind = if (p?.bug ?: bug) "bug" else "suggest"
        val t = if (p != null) "Info #${p.id}: ${p.title}".take(80) + " (${System.currentTimeMillis() % 100000})" else title?.value ?: ""
        BoardReport.submit(kind, t, details?.value ?: "") { ok, msg ->
            sending = false
            statusOk = ok
            status = if (ok) "Sent, thanks!" else "Not sent: $msg"
            if (ok) Minecraft.getInstance().execute { title?.value = ""; details?.value = "" }
        }
    }

    fun click(mx: Int, my: Int): Boolean {
        when {
            !browse && inside(mx, my, rects["bug"]) -> bug = true
            !browse && inside(mx, my, rects["feat"]) -> bug = false
            browse && rects.keys.any { it.startsWith("tab") && inside(mx, my, rects[it]) } -> {
                tab = rects.keys.first { it.startsWith("tab") && inside(mx, my, rects[it]) }.drop(3).toInt(); scroll = 0; unpick()
            }
            browse && inside(mx, my, rects["send"]) -> send()
            browse && picked != null && inside(mx, my, rects["cancel"]) -> { picked = null; focused = -1; details?.value = ""; status = "" }
            browse && inside(mx, my, rects["details"]) -> focused = 1
            browse -> {
                if (tab != 0) { focused = -1; return false }
                val c = BoardBrowse.cards.firstOrNull { inside(mx, my, rects["c${it.id}"]) } ?: run { focused = -1; return false }
                if (inside(mx, my, rects["v${c.id}"])) BoardBrowse.vote(c) else { if (picked !== c) unpick(); picked = c; focused = 1; status = "" }
            }
            inside(mx, my, rects["title"]) -> focused = 0
            inside(mx, my, rects["details"]) -> focused = 1
            inside(mx, my, rects["send"]) -> send()
            else -> { focused = -1; return false }
        }
        return true
    }

    fun key(input: KeyEvent): Boolean {
        if (browse && picked != null && input.key() == GLFW.GLFW_KEY_ESCAPE) { unpick(); return true }
        if (focused < 0 || input.key() == GLFW.GLFW_KEY_ESCAPE) return false
        if (input.key() == GLFW.GLFW_KEY_TAB) { if (!browse) focused = 1 - focused; return true }
        if (input.key() == GLFW.GLFW_KEY_ENTER || input.key() == GLFW.GLFW_KEY_KP_ENTER) {
            if (focused == 0) focused = 1 else send()
            return true
        }
        (if (focused == 0) title else details)?.keyPressed(input)
        return true
    }

    fun char(input: CharacterEvent): Boolean {
        if (focused < 0) return false
        (if (focused == 0) title else details)?.charTyped(input)
        return true
    }
}
