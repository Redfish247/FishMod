package fishmod.features.party.finder

import fishmod.compat.GLFW
import fishmod.compat.showScreen
import fishmod.features.HasUiOverlay
import fishmod.features.ScreenTheme
import fishmod.features.party.PartyFinder
import fishmod.features.party.finder.RuleEngine.State
import fishmod.utils.config.values.FishSettings
import fishmod.utils.data.PartyTools
import fishmod.utils.debug.FishDiag
import fishmod.utils.rendering.UiRecorder
import fishmod.utils.rendering.UiRenderer
import fishmod.utils.rendering.UiScale
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.components.EditBox
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.input.CharacterEvent
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.input.MouseButtonEvent
import net.minecraft.network.chat.Component

class FinderScreen(startAct: String, private val parent: Screen? = null) : Screen(Component.literal("FishMod Finder")), HasUiOverlay {

    private companion object {
        const val CANVAS_W = 1280f
        const val CANVAS_H = 820f
        const val PX = 90f
        const val PY = 16f
        const val PW = 1100f
        const val PH = 610f
        const val BX = PX + 14f
        const val BW = PW - 28f
        const val OPT_H = 29f
        const val OPT_VISIBLE = 10

        const val SCRIM = 0x73000000
        val PANEL get() = ScreenTheme.windowBg()
        val POP get() = ScreenTheme.SOLID_PANEL
        val HEAD = 0xFF111111.toInt()
        val LINE = 0xFF2D2D2D.toInt()
        val ROW = 0xFF121212.toInt()
        val BTN = 0xFF1E1E1E.toInt()
        val BTN_BD = 0xFF333333.toInt()
        val BTN_OPEN = 0xFF262626.toInt()
        val LIST_BD = 0xFF3A3A3A.toInt()
        val ACC get() = ScreenTheme.ACCENT
        val ACC_TXT get() = ScreenTheme.accentFg()
        val ACC_BG get() = (ScreenTheme.ACCENT and 0xFFFFFF) or 0x33000000
        val ON_ACC get() = ScreenTheme.onAccent()
        val TEXT get() = ScreenTheme.TEXT_COLOR
        val SUB get() = ScreenTheme.SUBTEXT_COLOR
        val SOFT get() = ScreenTheme.ink(0xC8)
        val OK_BG = 0xFF173A2A.toInt()
        val OK_FG = 0xFF8BE3AE.toInt()
        val BAD_BG = 0xFF4A2219.toInt()
        val BAD_FG = 0xFFFFB199.toInt()
        val UNK_BG = 0xFF262626.toInt()
        val GOLD_BG = 0xFF3A3220.toInt()
        val GOLD = 0xFFFFD479.toInt()
        val DIS_BG = 0xFF2A2A2A.toInt()
        val ERR_BD = 0xFFFF7A5C.toInt()

        val COLS = floatArrayOf(150f, 130f, 120f, BW - 24f - 616f - 60f, 50f, 62f, 104f)
        val SORTS = listOf("Best match", "Newest", "Fullest")
        val DEFAULT_MIN = mapOf(
            "cata.level" to 40.0, "class.avg" to 40.0, "mp" to 1000.0, "sb.level" to 200.0, "secrets.total" to 10000.0,
            "kuudra.t5" to 50.0, "kuudra.t4" to 50.0, "kuudra.total" to 100.0, "skill.fishing" to 30.0, "fish.trophy" to 500.0,
            "fish.seaCreatures" to 5000.0, "diana.mobs" to 1000.0, "diana.inquis" to 20.0, "diana.burrows" to 1000.0,
            "mining.hotm" to 7.0, "mining.mineshafts" to 50.0, "mining.corpses" to 50.0, "bestiary.milestone" to 10.0,
            "slayer.level" to 7.0, "slayer.total" to 100.0, "skill.combat" to 30.0,
        )
        val COINS = Regex("^(\\d+(?:\\.\\d+)?)\\s*([km]?)$", RegexOption.IGNORE_CASE)
        val TIME = Regex("^(?:(\\d{1,2}):)?(\\d{1,4})$")
        val DIGITS = Regex("^[0-9.]*$")
        val PRICE_CHARS = Regex("^[0-9.kmKM ]*$")
        val FLOOR_CHARS = Regex("^[0-9fmFM, ]*$")
    }

    private class Hit(val x: Float, val y: Float, val w: Float, val h: Float, val clip: FloatArray?, val act: (Int) -> Unit)

    private class Drop(
        val key: String, val x: Float, val y: Float, val w: Float, val h: Float, val options: List<String>,
        val selected: Int, val accent: Boolean, val up: Boolean, val pick: (Int) -> Unit,
    ) { var scroll = 0; var ry = 0f; var rw = 0f; var rh = 0f }

    private class Tag(val text: String, val bg: Int, val fg: Int)

    private class MRule(
        var t: String, var floor: String = "M7", val floors: MutableList<String> = mutableListOf("M5", "M6", "M7"),
        var rank: String = "S+", var maxSec: Int = 300, var stat: String = "", var min: Double = 0.0,
        var cls: String = "Mage", var item: String = "", var rarity: String = "LEGENDARY", var stars: Int = 0,
    ) {
        fun toRule(): Rule = when (t) {
            "pb" -> Rule(t, floor = floor, rank = rank, maxSec = maxSec)
            "pbr" -> Rule(t, floors = floors.toList(), rank = rank, maxSec = maxSec)
            "stat" -> Rule(t, stat = stat, min = min)
            "cls" -> Rule(t, cls = cls, min = min)
            "item" -> Rule(t, item = item, stars = stars.takeIf { it > 0 })
            else -> Rule(t, rarity = rarity)
        }
    }

    private val reg get() = FinderRegistry.data
    private var act = FinderRegistry.act(startAct) ?: FinderRegistry.data.acts.first()
    private var tab = 0
    private val hits = ArrayList<Hit>()
    private val wheels = ArrayList<Hit>()
    private var clip: FloatArray? = null
    private var drop: Drop? = null
    private var tip: List<String>? = null
    private var mx = 0f
    private var my = 0f
    private var vw = 0
    private var vh = 0
    private var s = 1f
    private var ox = 0f
    private var oy = 0f

    private var fMode = ""
    private var fTier = 0
    private var fRole = ""
    private var fQualify = false
    private var fSort = 0
    private var listScroll = 0f
    private var listMax = 0f
    private var ruleScroll = 0f
    private var ruleMax = 0f
    private var rulesToEnd = false
    private val expanded = HashSet<String>()

    private var cMode = ""
    private var cTier = 1
    private var cPrice: String? = null
    private var cNote = ""
    private val cNeed = LinkedHashSet<String>()
    private var cNeedAuto = true
    private val cRules = ArrayList<MRule>()
    private var cAutoKick = false
    private var cAutoAccept = FishSettings.finderAutoAcceptDefault
    private var posting = false
    private var started = false

    private lateinit var edit: EditBox
    private var editKey: String? = null
    private var editCommit: ((String) -> Unit)? = null
    private var editFilter: Regex? = null
    private var editRect: FloatArray? = null

    override fun init() {
        vw = (width / UiScale.factor()).toInt()
        vh = (height / UiScale.factor()).toInt()
        s = minOf(vw / CANVAS_W, vh / CANVAS_H)
        ox = vw / 2f - (PX + PW / 2f) * s
        oy = vh / 2f - (PY + PH / 2f) * s
        if (!::edit.isInitialized) edit = EditBox(font, 0, 0, 100, 20, Component.literal("Finder input"))
        if (!started) { started = true; switchAct(act.id) }
    }

    override fun removed() {
        commitEdit()
        Finder.viewing.remove(act.id)
        super.removed()
    }

    override fun onClose() {
        if (parent != null) Minecraft.getInstance().showScreen(parent) else super.onClose()
    }

    private fun switchAct(id: String) {
        editKey = null
        Finder.viewing.remove(act.id)
        act = FinderRegistry.act(id) ?: return
        Finder.viewing.add(act.id)
        if (!act.hypixel) Finder.fetch(act.id)
        fMode = ""; fTier = 0; fRole = ""; listScroll = 0f; ruleScroll = 0f
        expanded.clear()
        resetCreate()
    }

    private fun resetCreate() {
        val m = Finder.mine?.takeIf { it.act == act.id }
        cMode = m?.mode ?: act.modes.firstOrNull() ?: ""
        cTier = m?.tier ?: 1
        cNeed.clear()
        m?.need?.let { cNeed.addAll(it) }
        cNeedAuto = m == null && act.multiRole
        if (cNeedAuto) autoNeed()
        else if (cNeed.isEmpty() && !act.multiRole && act.roles.isNotEmpty()) cNeed.add(act.roles.first())
        cRules.clear()
        m?.rules?.forEach { cRules.add(fromRule(it)) }
        cAutoKick = m?.autoKick ?: false
        if (m == null && act.id == "dungeons" && FishSettings.pfAutoKick) oldKickPreset()
        cAutoAccept = m?.autoAccept ?: FishSettings.finderAutoAcceptDefault
        cNote = m?.note ?: ""
        cPrice = m?.pricePerBoss?.let(::coins)?.takeIf { it != defaultPrice() }
    }

    private fun oldKickPreset() {
        val classes = FinderRegistry.data.classes
        val floor = (if (FishSettings.pfAutoKickMaster) "M" else "F") + FishSettings.pfAutoKickFloor.coerceIn(1, 7)
        cRules.add(MRule("pb", floor = floor, maxSec = FishSettings.pfAutoKickMaxSeconds.coerceIn(1, 3600)))
        FishSettings.pfAutoKickMinSecretsK.takeIf { it > 0 }?.let { cRules.add(MRule("stat", stat = "secrets.total", min = it * 1000.0)) }
        classes.mapNotNull { PartyFinder.cataReqFor(it).takeIf { v -> v > 0 } }.minOrNull()?.let { cRules.add(MRule("stat", stat = "cata.level", min = it.toDouble())) }
        classes.mapNotNull { PartyFinder.mpReqFor(it).takeIf { v -> v > 0 } }.minOrNull()?.let { cRules.add(MRule("stat", stat = "mp", min = it.toDouble())) }
        cAutoKick = true
    }

    private fun autoNeed() {
        cNeed.clear()
        val mine = PartyFinder.myClass()
        act.roles.filterTo(cNeed) { it != mine }
        if (cNeed.size > act.max - 1) cNeed.clear()
    }

    private fun fromRule(r: Rule) = MRule(
        r.t, floor = r.floor ?: "M7", floors = r.floors?.toMutableList() ?: mutableListOf("M7"), rank = r.rank ?: "S+",
        maxSec = r.maxSec ?: 300, stat = r.stat ?: "", min = r.min ?: 0.0, cls = r.cls ?: "Mage", item = r.item ?: "", rarity = r.rarity ?: "LEGENDARY", stars = r.stars ?: 0,
    )

    private fun defRule(t: String): MRule = when (t) {
        "pbr" -> MRule(t, maxSec = 330)
        "stat" -> act.stats.first().let { MRule(t, stat = it, min = DEFAULT_MIN[it] ?: 1.0) }
        "cls" -> MRule(t, min = 40.0)
        "item" -> MRule(t, item = act.items.firstOrNull() ?: "")
        else -> MRule(t)
    }

    private fun clampTier() {
        val cap = act.tierCap(cMode)
        if (cap > 0) cTier = cTier.coerceIn(1, cap)
    }

    private fun defaultPrice(): String = coins(act.price(cMode, cTier))

    private fun currentMembers(): Int = if (PartyTools.isInParty()) PartyTools.getMemberUuids().size.coerceAtLeast(1) else 1

    private fun draft(): Listing {
        val slayer = act.tierCaps != null
        return Listing(
            act = act.id, mode = cMode,
            tier = if (slayer) cTier else null,
            pricePerBoss = if (slayer) parseCoins(cPrice ?: defaultPrice()) else null,
            need = act.roles.filter { it in cNeed }, members = currentMembers(), max = act.max, note = cNote.trim(),
            rules = cRules.map { it.toRule() }, autoKick = cAutoKick, autoAccept = !act.hypixel && cAutoAccept,
        )
    }

    private fun post() {
        if (PartyTools.isInParty() && !PartyTools.amLeader()) { Finder.setStatus("§cOnly the party leader can post"); return }
        if (act.tierCaps != null && !cPrice.isNullOrBlank() && parseCoins(cPrice!!) == null) { Finder.setStatus("§cPrice: write it like 500k or 1.5m"); return }
        val d = draft()
        if (act.multiRole && d.need.size > act.max - d.members) { Finder.setStatus("§cLooking for more players than your party has room for"); return }
        posting = true
        Finder.post(d) { ok ->
            posting = false
            if (ok && act.hypixel) Finder.setStatus("§aRules posted. Now create the group at ${act.npc}.")
        }
    }

    private fun coins(n: Long): String = when {
        n <= 0 -> ""
        n >= 1_000_000 -> "%.1f".format(java.util.Locale.ROOT, n / 1_000_000.0).removeSuffix(".0") + "m"
        n >= 1_000 -> "${n / 1_000}k"
        else -> n.toString()
    }

    private fun parseCoins(s: String): Long? {
        if (s.isBlank()) return null
        val m = COINS.matchEntire(s.trim()) ?: return null
        val mult = when (m.groupValues[2].lowercase()) { "m" -> 1_000_000.0; "k" -> 1_000.0; else -> 1.0 }
        return (m.groupValues[1].toDouble() * mult).toLong()
    }

    private fun parseTime(s: String): Int? {
        val m = TIME.matchEntire(s.trim()) ?: return null
        val min = m.groupValues[1].toIntOrNull() ?: 0
        val sec = m.groupValues[2].toInt()
        if (m.groupValues[1].isNotEmpty() && sec >= 60) return null
        return (min * 60 + sec).takeIf { it in 1..3600 }
    }

    private fun num(v: Double): String = if (v == Math.floor(v)) v.toLong().toString() else "%.1f".format(java.util.Locale.ROOT, v)

    private fun age(created: Long): String {
        val s = (System.currentTimeMillis() / 1000 - created).coerceAtLeast(0)
        return "${s / 60}m ${s % 60}s"
    }

    private fun canvasX(realX: Double): Float = ((realX / UiScale.factor()).toFloat() - ox) / s
    private fun canvasY(realY: Double): Float = ((realY / UiScale.factor()).toFloat() - oy) / s

    private fun inside(px: Float, py: Float, x: Float, y: Float, w: Float, h: Float) = px >= x && px < x + w && py >= y && py < y + h

    override fun mouseClicked(click: MouseButtonEvent, doubled: Boolean): Boolean {
        val x = canvasX(click.x())
        val y = canvasY(click.y())
        val btn = click.button()
        drop?.let { d ->
            if (inside(x, y, d.x, d.ry, d.rw, d.rh)) {
                val i = d.scroll + ((y - d.ry - 4f) / OPT_H).toInt()
                if (i in d.options.indices) d.pick(i)
            }
            drop = null
            return true
        }
        editRect?.let { if (editKey != null && inside(x, y, it[0], it[1], it[2], it[3])) return true }
        commitEdit()
        for (h in hits.asReversed()) {
            if (!inside(x, y, h.x, h.y, h.w, h.h)) continue
            val c = h.clip
            if (c != null && !inside(x, y, c[0], c[1], c[2], c[3])) continue
            h.act(btn)
            return true
        }
        return super.mouseClicked(click, doubled)
    }

    override fun mouseScrolled(mouseX: Double, mouseY: Double, horizontalAmount: Double, verticalAmount: Double): Boolean {
        val dir = if (verticalAmount > 0) 1 else if (verticalAmount < 0) -1 else return true
        drop?.let { d -> d.scroll = (d.scroll - dir).coerceIn(0, (d.options.size - OPT_VISIBLE).coerceAtLeast(0)); return true }
        val x = canvasX(mouseX)
        val y = canvasY(mouseY)
        for (w in wheels.asReversed()) if (inside(x, y, w.x, w.y, w.w, w.h)) { w.act(dir); return true }
        return true
    }

    private fun startEdit(key: String, value: String, max: Int, filter: Regex?, commit: (String) -> Unit) {
        commitEdit()
        editKey = key
        editCommit = commit
        editFilter = filter
        edit.setMaxLength(max)
        edit.value = value
        edit.isFocused = true
        edit.moveCursorToEnd(false)
    }

    private fun commitEdit() {
        if (editKey == null) return
        editKey = null
        edit.isFocused = false
        val c = editCommit
        editCommit = null
        c?.invoke(edit.value)
    }

    override fun keyPressed(input: KeyEvent): Boolean {
        if (input.key() == GLFW.GLFW_KEY_ESCAPE && drop != null) { drop = null; return true }
        if (editKey != null) {
            when (input.key()) {
                GLFW.GLFW_KEY_ESCAPE, GLFW.GLFW_KEY_ENTER, GLFW.GLFW_KEY_KP_ENTER, GLFW.GLFW_KEY_TAB -> commitEdit()
                else -> edit.keyPressed(input)
            }
            return true
        }
        return super.keyPressed(input)
    }

    override fun charTyped(input: CharacterEvent): Boolean {
        if (editKey != null && editFilter?.matches(input.codepointAsString()) != false) edit.charTyped(input)
        return true
    }

    override fun extractRenderState(ctx: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, delta: Float) {
        try { renderAll(mouseX.toDouble(), mouseY.toDouble()) } catch (e: Exception) { FishDiag.fail("FinderScreen.1", "finder screen render failed", e) }
        super.extractRenderState(ctx, mouseX, mouseY, delta)
    }

    private fun renderAll(mouseX: Double, mouseY: Double) {
        mx = canvasX(mouseX); my = canvasY(mouseY)
        hits.clear(); wheels.clear(); tip = null; clip = null; editRect = null
        UiRecorder.clear()
        UiRecorder.setTransform(s, ox, oy, 1f)
        UiRecorder.fillRect(-ox / s, -oy / s, vw / s, vh / s, SCRIM)
        UiRecorder.dropShadow(PX, PY + 12f, PW, PH, 12f, 40f, 0x80000000.toInt())
        box(PX, PY, PW, PH, 12f, PANEL, LINE)
        var y = header()
        if (Finder.inFoundParty()) y = partyBar(y)
        if (tab == 0) browse(y + 12f) else create(y + 12f)
        drop?.let(::drawDrop)
        tip?.let(::drawTip)
    }

    private fun fs(css: Float) = css * 1.33f

    private fun txt(s: String, x: Float, y: Float, css: Float, color: Int, bold: Boolean = false) {
        if (bold) UiRecorder.textBold(s, x, y, fs(css), color) else UiRecorder.text(s, x, y, fs(css), color)
    }

    private fun txtMid(s: String, x: Float, y: Float, h: Float, css: Float, color: Int, bold: Boolean = false) = txt(s, x, y + (h - fs(css)) / 2f, css, color, bold)

    private fun tw(s: String, css: Float, bold: Boolean = false): Float = if (bold) UiRecorder.textWidthBold(s, fs(css)) else UiRecorder.textWidth(s, fs(css))

    private fun fit(s: String, maxW: Float, css: Float, bold: Boolean = false): String {
        if (tw(s, css, bold) <= maxW) return s
        var n = s.length
        while (n > 0 && tw(s.substring(0, n) + "…", css, bold) > maxW) n--
        return s.substring(0, n) + "…"
    }

    private fun box(x: Float, y: Float, w: Float, h: Float, r: Float, fill: Int, border: Int) =
        UiRecorder.roundedRectRing(x, y, w, h, r, 1f, fill, border)

    private fun bright(c: Int): Int {
        if (c ushr 24 == 0) return c
        fun ch(v: Int) = (v * 1.15f).toInt().coerceAtMost(255)
        return (c and 0xFF000000.toInt()) or (ch((c shr 16) and 0xFF) shl 16) or (ch((c shr 8) and 0xFF) shl 8) or ch(c and 0xFF)
    }

    private fun over(x: Float, y: Float, w: Float, h: Float): Boolean {
        if (drop != null || !inside(mx, my, x, y, w, h)) return false
        val c = clip ?: return true
        return inside(mx, my, c[0], c[1], c[2], c[3])
    }

    private fun hit(x: Float, y: Float, w: Float, h: Float, act: (Int) -> Unit) { hits.add(Hit(x, y, w, h, clip, act)) }

    private fun beginClip(x: Float, y: Float, w: Float, h: Float) {
        clip = floatArrayOf(x, y, w, h)
        UiRecorder.pushScissor(x, y, w, h)
    }

    private fun endClip() {
        UiRecorder.popScissor()
        clip = null
    }

    private fun button(
        label: String, x: Float, y: Float, h: Float, css: Float, fill: Int, border: Int, fg: Int,
        bold: Boolean = false, r: Float = 6f, padX: Float = 12f, minW: Float = 0f, enabled: Boolean = true, onClick: () -> Unit,
    ): Float {
        val w = maxOf(minW, tw(label, css, bold) + padX * 2f)
        val hov = enabled && over(x, y, w, h)
        box(x, y, w, h, r, if (hov) bright(fill) else fill, if (hov) bright(border) else border)
        txtMid(label, x + (w - tw(label, css, bold)) / 2f, y, h, css, fg, bold)
        if (enabled) hit(x, y, w, h) { if (it == 0) onClick() }
        return x + w
    }

    private fun chevron(x: Float, cy: Float, up: Boolean) {
        val a = if (up) 1.5f else -1.5f
        UiRecorder.line(x + 2f, cy + a, x + 5f, cy - a, 1.5f, SUB)
        UiRecorder.line(x + 5f, cy - a, x + 8f, cy + a, 1.5f, SUB)
    }

    private fun dropdown(
        key: String, label: String, x: Float, y: Float, w: Float, h: Float, options: List<String>, selected: Int,
        accent: Boolean = false, up: Boolean = false, pick: (Int) -> Unit,
    ): Float {
        val width = maxOf(w, 10f + tw(label, 12f) + 8f + 10f + 8f)
        val open = drop?.key == key
        val hov = over(x, y, width, h)
        val bg = if (accent) 0 else if (open) BTN_OPEN else BTN
        val bd = if (accent || open) ACC else BTN_BD
        box(x, y, width, h, 6f, if (hov) bright(bg) else bg, if (hov) bright(bd) else bd)
        txtMid(label, x + 10f, y, h, 12f, if (accent) ACC_TXT else TEXT)
        chevron(x + width - 18f, y + h / 2f, open != up)
        hit(x, y, width, h) { if (it == 0) drop = Drop(key, x, y, width, h, options, if (accent) -1 else selected, accent, up, pick) }
        return x + width
    }

    private fun checkbox(label: String, on: Boolean, x: Float, y: Float, h: Float, color: Int, click: () -> Unit): Float {
        val w = 13f + 6f + tw(label, 12f)
        val by = y + (h - 13f) / 2f
        if (on) {
            UiRecorder.fillRoundedRect(x, by, 13f, 13f, 3f, ACC)
            txt("✓", x + 2f, by - 1f, 10f, ON_ACC, true)
        } else box(x, by, 13f, 13f, 3f, BTN, SUB)
        txtMid(label, x + 19f, y, h, 12f, if (over(x, y, w, h)) TEXT else color)
        hit(x, y, w, h) { if (it == 0) click() }
        return x + w
    }

    private fun input(
        key: String, value: String, x: Float, y: Float, w: Float, h: Float, fg: Int, bad: Boolean, placeholder: String,
        max: Int, filter: Regex?, r: Float = 7f, commit: (String) -> Unit,
    ) {
        val focused = editKey == key
        if (focused) editRect = floatArrayOf(x, y, w, h)
        box(x, y, w, h, r, PANEL, if (focused) ACC else if (bad) ERR_BD else BTN_BD)
        val pad = 8f
        UiRecorder.pushScissor(x + 1f, y + 1f, w - 2f, h - 2f)
        if (focused) {
            val text = edit.value
            val cur = edit.cursorPosition.coerceIn(0, text.length)
            val cx = tw(text.substring(0, cur), 12f)
            val scroll = maxOf(0f, cx - (w - pad * 2f))
            txtMid(text, x + pad - scroll, y, h, 12f, fg)
            if ((System.currentTimeMillis() / 500) % 2 == 0L) UiRecorder.fillRect(x + pad + cx - scroll, y + 6f, 1f, h - 12f, TEXT)
        } else if (value.isEmpty()) txtMid(placeholder, x + pad, y, h, 12f, SUB)
        else txtMid(fit(value, w - pad * 2f, 12f), x + pad, y, h, 12f, fg)
        UiRecorder.popScissor()
        hit(x, y, w, h) { if (it == 0) startEdit(key, value, max, filter, commit) }
    }

    private fun legacy(s: String, x: Float, y: Float, h: Float, css: Float, maxW: Float) {
        val plain = s.replace(Regex("§."), "")
        val color = when { s.startsWith("§c") -> BAD_FG; s.startsWith("§a") -> OK_FG; else -> SOFT }
        txtMid(fit(plain, maxW, css), x, y, h, css, color)
    }

    private fun recentStatus(): String? = Finder.status.takeIf { it.isNotEmpty() && System.currentTimeMillis() - Finder.statusAt < 10_000L }

    private fun header(): Float {
        UiRecorder.fillRectTopRounded(PX + 1f, PY + 1f, PW - 2f, 51f, 11f, HEAD)
        UiRecorder.fillRect(PX + 1f, PY + 52f, PW - 2f, 1f, LINE)
        val y = PY + 10f
        var x = BX
        txtMid("FishMod Finder", x, y, 32f, 17f, TEXT, true)
        x += tw("FishMod Finder", 17f, true) + 14f
        val acts = reg.acts
        val labels = acts.map { a -> if (a.hypixel) a.label else a.label + "  · " + Finder.listings.values.count { it.act == a.id } }
        x = dropdown("act", labels[acts.indexOf(act).coerceAtLeast(0)], x, y, 150f, 32f, labels, acts.indexOf(act)) { switchAct(acts[it].id) } + 14f
        for ((i, name) in listOf("Browse", "Create").withIndex()) {
            val on = tab == i
            x = button(name, x, y, 32f, 13f, if (on) ACC_BG else BTN, if (on) ACC else BTN_BD, TEXT, bold = true, r = 7f, padX = 14f) { tab = i; drop = null } + 6f
        }
        button("✕", PX + PW - 14f - 28f, PY + 12f, 28f, 13f, BTN, BTN_BD, TEXT, minW = 28f, padX = 0f) { onClose() }
        return PY + 53f
    }

    private fun partyBar(y: Float): Float {
        UiRecorder.fillRect(PX + 1f, y, PW - 2f, 44f, ACC_BG)
        UiRecorder.fillRect(PX + 1f, y + 43f, PW - 2f, 1f, ACC)
        val title = "In ${Finder.joinedLeader}'s party"
        txtMid(title, BX, y + 8f, 28f, 12f, TEXT, true)
        txtMid("${PartyTools.getMemberUuids().size} members", BX + tw(title, 12f, true) + 12f, y + 8f, 28f, 12f, SOFT)
        val lw = tw("Leave party", 12f) + 24f
        button("Leave party", PX + PW - 14f - lw, y + 8f, 28f, 12f, BTN, BTN_BD, BAD_FG) { Finder.leaveParty() }
        return y + 44f
    }

    private fun qualifies(l: Listing): Boolean? = Finder.myChecks(l)?.let(RuleEngine::passes)

    private fun pass(l: Listing): Boolean {
        if (fMode.isNotEmpty() && l.mode != fMode) return false
        if (fTier > 0 && l.tier != fTier) return false
        if (fRole.isNotEmpty() && l.need.isNotEmpty() && fRole !in l.need) return false
        if (fQualify && qualifies(l) != true && l.leader.uuid != Finder.me()) return false
        return true
    }

    private fun sorted(rows: List<Listing>): List<Listing> = when (fSort) {
        1 -> rows.sortedByDescending { it.created }
        2 -> rows.sortedByDescending { it.members }
        else -> rows.sortedWith(compareByDescending<Listing> { it.leader.uuid == Finder.me() }.thenByDescending { qualifies(it) == true }.thenByDescending { it.members }.thenByDescending { it.created })
    }

    private fun filterLabel(label: String, x: Float, y: Float): Float {
        txtMid(label, x, y, 30f, 12f, SUB)
        return x + tw(label, 12f) + 6f
    }

    private fun browse(y0: Float) {
        val bottom = PY + PH - 12f
        if (act.hypixel) {
            val s = "${act.label} parties are listed by Hypixel: open the Party Finder at ${act.npc}."
            val w = tw(s, 13f)
            txt(s, PX + (PW - w) / 2f, y0 + 30f, 13f, SUB)
            if (over(PX + (PW - w) / 2f, y0 + 30f, w, 18f)) tip = listOf(
                "Post your FishMod rules in Create first,",
                "then create the group in Hypixel's menu.",
                "Auto-kick checks everyone who joins against your rules.",
            )
            return
        }
        var x = BX
        val y = y0
        if (act.modes.size > 1) {
            val opts = listOf("Any") + act.modes
            x = dropdown("fMode", fMode.ifEmpty { "Any" }, filterLabel(act.modeLabel, x, y), y, 120f, 30f, opts, opts.indexOf(fMode.ifEmpty { "Any" })) { fMode = if (it == 0) "" else act.modes[it - 1] } + 14f
        }
        if (act.tierCaps != null) {
            val opts = listOf("Any") + (1..5).map { "T$it" }
            x = dropdown("fTier", opts[fTier], filterLabel("Tier", x, y), y, 70f, 30f, opts, fTier) { fTier = it } + 14f
        }
        if (act.roles.isNotEmpty()) {
            val opts = listOf("Any") + act.roles
            x = dropdown("fRole", fRole.ifEmpty { "Any" }, filterLabel("Looking for", x, y), y, 150f, 30f, opts, opts.indexOf(fRole.ifEmpty { "Any" })) { fRole = if (it == 0) "" else act.roles[it - 1] } + 14f
        }
        x = dropdown("fSort", SORTS[fSort], filterLabel("Sort", x, y), y, 110f, 30f, SORTS, fSort) { fSort = it } + 14f
        x = checkbox("Only ones I qualify for", fQualify, x, y, 30f, SUB) { fQualify = !fQualify } + 14f
        val note = recentStatus()
        val right = BX + BW
        if (note != null) legacy(note, maxOf(x, right - tw(note.replace(Regex("§."), ""), 12f)), y, 30f, 12f, right - x)
        else {
            val s = if (Finder.isFetching(act.id)) "Loading…" else "Listings from the FishMod board"
            txtMid(s, right - tw(s, 12f), y, 30f, 12f, SUB)
        }

        val hy = y + 40f
        val heads = listOf("LEADER", act.modeLabel.uppercase(), "NEEDS", "REQUIREMENTS (click row for details)", "PARTY", "AGE", "")
        var cx = BX + 12f
        for ((i, h) in heads.withIndex()) { txt(h, cx, hy, 11f, SUB, true); cx += COLS[i] + 10f }

        val top = hy + fs(11f) + 10f
        val all = Finder.listings.values.filter { it.act == act.id }
        val rows = sorted(all.filter(::pass))
        if (rows.isEmpty()) {
            val hidden = if (fQualify && all.isNotEmpty()) "${all.size} hidden by \"Only ones I qualify for\"." else ""
            val s = if (Finder.isFetching(act.id) && all.isEmpty()) "Loading…" else "No parties match. $hidden".trim()
            txt(s, PX + (PW - tw(s, 13f)) / 2f, top + 30f, 13f, SUB)
            return
        }
        listScroll = listScroll.coerceIn(0f, listMax)
        beginClip(BX, top, BW, bottom - top)
        wheels.add(Hit(BX, top, BW, bottom - top, null) { d -> listScroll = (listScroll - d * 40f).coerceIn(0f, listMax) })
        var ry = top - listScroll
        for (l in rows) {
            val checks = Finder.myChecks(l)
            val tags = tags(l, checks)
            val main = maxOf(34f, 32f, tagsHeight(tags)) + 16f
            val details = if (l.id in expanded) 15f + maxOf(1, l.rules.size) * (fs(12f) + 3f) else 0f
            if (ry + main + details >= top && ry <= bottom) row(l, checks, tags, ry, main, details)
            ry += main + details + 6f
        }
        listMax = maxOf(0f, ry + listScroll - 6f - bottom)
        endClip()
    }

    private fun tags(l: Listing, checks: List<RuleEngine.Check>?): List<Tag> {
        val out = ArrayList<Tag>()
        l.pricePerBoss?.takeIf { it > 0 }?.let { out.add(Tag("${coins(it)} / boss", GOLD_BG, GOLD)) }
        if (l.rules.isEmpty()) out.add(Tag("No requirements", BTN, SOFT))
        l.rules.forEachIndexed { i, r ->
            val label = RuleEngine.label(r)
            out.add(when (checks?.getOrNull(i)?.state) {
                State.OK -> Tag("✓ $label", OK_BG, OK_FG)
                State.FAIL -> Tag("✗ $label", BAD_BG, BAD_FG)
                else -> Tag("? $label", UNK_BG, SOFT)
            })
        }
        return out
    }

    private fun tagW(t: Tag) = tw(t.text, 11f, true) + 14f

    private fun tagsHeight(tags: List<Tag>): Float {
        val th = fs(11f) + 6f
        var x = 0f
        var lines = 1
        for (t in tags) {
            val w = tagW(t)
            if (x > 0f && x + w > COLS[3]) { lines++; x = 0f }
            x += w + 4f
        }
        return lines * th + (lines - 1) * 4f
    }

    private fun row(l: Listing, checks: List<RuleEngine.Check>?, tags: List<Tag>, y: Float, main: Float, details: Float) {
        val mine = l.leader.uuid == Finder.me()
        val open = l.id in expanded
        box(BX, y, BW, main + details, 8f, if (mine) ACC_BG else ROW, if (mine) ACC else if (open) LIST_BD else LINE)
        hit(BX, y, BW, main) { if (it == 0 && !expanded.add(l.id)) expanded.remove(l.id) }
        val cy = y + 8f
        val ch = main - 16f
        var x = BX + 12f
        val name = fishmod.cosmetic.RemoteNicks.plainFor(l.leader.name)
        val ny = cy + (ch - 32f) / 2f
        txt(fit(name, COLS[0], 13f, true), x, ny, 13f, TEXT, true)
        if (l.note.isNotBlank()) txt(fit(l.note, COLS[0], 11f), x, ny + fs(13f), 11f, SUB)
        x += COLS[0] + 10f
        txtMid(fit(l.mode + (l.tier?.let { " T$it" } ?: ""), COLS[1], 12f), x, cy, ch, 12f, TEXT)
        x += COLS[1] + 10f
        val need = if (act.roles.isEmpty()) "—" else if (l.need.isEmpty()) "Any" else l.need.joinToString(", ")
        txtMid(fit(need, COLS[2], 12f), x, cy, ch, 12f, TEXT)
        x += COLS[2] + 10f
        val th = fs(11f) + 6f
        var tx = x
        var ty = cy + (ch - tagsHeight(tags)) / 2f
        for (t in tags) {
            val w = tagW(t)
            if (tx > x && tx + w > x + COLS[3]) { tx = x; ty += th + 4f }
            UiRecorder.fillRoundedRect(tx, ty, w, th, 5f, t.bg)
            txt(t.text, tx + 7f, ty + 3f, 11f, t.fg, true)
            tx += w + 4f
        }
        x += COLS[3] + 10f
        val fill = if (l.members >= l.max) BAD_FG else TEXT
        txtMid("${l.members}/${l.max}", x, cy, ch, 12f, fill)
        x += COLS[4] + 10f
        val secs = System.currentTimeMillis() / 1000 - l.created
        txtMid(if (mine) "live ♥" else age(l.created), x, cy, ch, 11f, if (!mine && secs > 480) BAD_FG else SUB)
        x += COLS[5] + 10f
        joinButton(l, checks, mine, x, cy + (ch - 34f) / 2f)
        if (open) {
            UiRecorder.fillRect(BX + 1f, y + main, BW - 2f, 1f, LINE)
            var dy = y + main + 5f
            if (l.rules.isEmpty()) txt("Anyone can join.", BX + 12f, dy, 12f, SUB)
            l.rules.forEachIndexed { i, r ->
                val c = checks?.getOrNull(i)
                val (mark, col) = when (c?.state) { State.OK -> "✓" to OK_FG; State.FAIL -> "✗" to BAD_FG; else -> "?" to SUB }
                txt("$mark ${RuleEngine.label(r)}  ·  ${c?.detail ?: "loading your stats"}", BX + 12f, dy, 12f, col)
                dy += fs(12f) + 3f
            }
        }
    }

    private fun joinButton(l: Listing, checks: List<RuleEngine.Check>?, mine: Boolean, x: Float, y: Float) {
        val w = COLS[6]
        fun off(label: String) = button(label, x, y, 34f, 12f, DIS_BG, DIS_BG, SUB, bold = true, r = 7f, minW = w, padX = 0f, enabled = false) {}
        when {
            mine -> off("Your listing")
            Finder.requested?.id == l.id -> off("Asked…")
            l.members >= l.max -> off("Full")
            checks == null -> off("Checking…")
            !RuleEngine.passes(checks) -> {
                off("Not eligible")
                if (over(x, y, w, 34f)) tip = checks.filter { !it.ok }.map { "${if (it.state == State.FAIL) "✗" else "?"} ${it.detail}" }
            }
            else -> button("Join", x, y, 34f, 12f, ACC, ACC, ON_ACC, bold = true, r = 7f, minW = w, padX = 0f) { Finder.requestJoin(l) }
        }
    }

    private class Item(val w: Float, val h: Float, val draw: (Float, Float) -> Unit)

    private fun fieldLabel(s: String, x: Float, y: Float) = txt(s, x, y, 11f, SUB, true)

    private fun create(y0: Float) {
        val mine = Finder.mine
        val mineHere = mine?.takeIf { it.act == act.id }
        val labelH = fs(11f) + 6f
        val items = ArrayList<Item>()
        items.add(Item(170f, labelH + 32f) { x, y ->
            fieldLabel(act.modeLabel.uppercase(), x, y)
            dropdown("cMode", cMode, x, y + labelH, 170f, 32f, act.modes, act.modes.indexOf(cMode)) {
                cMode = act.modes[it]; clampTier()
            }
        })
        if (act.tierCaps != null) {
            val def = defaultPrice()
            val hint = "default for $cMode T$cTier: ${def.ifEmpty { "none" }}"
            val resetW = tw("Reset", 11f) + 16f
            items.add(Item(maxOf(80f + resetW + 6f, tw(hint, 11f)), labelH + 32f + 6f + fs(11f)) { x, y ->
                fieldLabel("PRICE PER BOSS", x, y)
                val p = cPrice ?: def
                input("price", p, x, y + labelH, 80f, 32f, GOLD, p.isNotBlank() && parseCoins(p) == null, "none", 12, PRICE_CHARS) { v ->
                    cPrice = v.trim().takeIf { it != def }
                }
                if (cPrice != null) button("Reset", x + 86f, y + labelH, 32f, 11f, 0, BTN_BD, SOFT, padX = 8f) { cPrice = null }
                txt(hint, x, y + labelH + 38f, 11f, SUB)
            })
            val cap = act.tierCap(cMode).coerceAtLeast(1)
            val opts = (1..cap).map { "T$it" }
            items.add(Item(80f, labelH + 32f) { x, y ->
                fieldLabel("TIER", x, y)
                dropdown("cTier", "T$cTier", x, y + labelH, 80f, 32f, opts, cTier - 1) { cTier = it + 1 }
            })
        }
        if (act.roles.isNotEmpty()) {
            val hint = when {
                mineHere != null -> "(live: updates as people join)"
                !act.multiRole -> "(pick one)"
                !cNeedAuto -> "(custom)"
                act.id == "dungeons" -> "(auto: classes not in your party yet)"
                else -> "(none picked = any)"
            }
            val showReset = act.multiRole && !cNeedAuto && mineHere == null
            val pills = act.roles.sumOf { (tw(it, 12f) + 24f).toDouble() }.toFloat() + if (showReset) tw("Reset to auto", 12f) + 24f else 0f
            val head = tw("LOOKING FOR ", 11f, true) + tw(hint, 11f)
            items.add(Item(maxOf(pills, head), labelH + 32f) { x, y ->
                fieldLabel("LOOKING FOR", x, y)
                txt(hint, x + tw("LOOKING FOR ", 11f, true), y, 11f, if (cNeedAuto && mineHere == null) ACC_TXT else SUB)
                var px = x
                for (r in act.roles) {
                    val on = r in cNeed
                    px = button(r, px, y + labelH, 32f, 12f, if (on) ACC_BG else BTN, if (on) ACC else BTN_BD, TEXT, padX = 10f) {
                        if (act.multiRole) { cNeedAuto = false; if (!cNeed.remove(r)) cNeed.add(r) } else { cNeed.clear(); cNeed.add(r) }
                    } + 4f
                }
                if (showReset) button("Reset to auto", px, y + labelH, 32f, 12f, 0, BTN_BD, TEXT, padX = 10f) { cNeedAuto = true; autoNeed() }
            })
        }

        val cardX = BX
        val innerL = cardX + 14f
        val innerR = cardX + BW - 14f
        var x = innerL
        var y = y0 + 12f
        var lineH = 0f
        val placed = ArrayList<Triple<Item, Float, Float>>()
        for (it in items) {
            if (x > innerL && x + it.w > innerR) { x = innerL; y += lineH + 12f; lineH = 0f }
            placed.add(Triple(it, x, y))
            x += it.w + 20f
            lineH = maxOf(lineH, it.h)
        }
        if (x > innerL && x + 180f > innerR) { x = innerL; y += lineH + 12f; lineH = 0f }
        val noteX = x
        val noteY = y
        lineH = maxOf(lineH, labelH + 32f)
        val cardH = y + lineH + 12f - y0
        box(cardX, y0, BW, cardH, 10f, ROW, LINE)
        for ((it, ix, iy) in placed) it.draw(ix, iy)
        fieldLabel("NOTE", noteX, noteY)
        input("note", cNote, noteX, noteY + labelH, innerR - noteX, 32f, TEXT, false, "optional", reg.noteMax, null) { cNote = it }

        val bottom = PY + PH - 12f
        val footH = if (mineHere != null) 50f else 49f
        val footY = bottom - footH
        val addY = footY - 8f - 34f
        val ry0 = y0 + cardH + 12f
        txt("REQUIREMENTS", BX, ry0, 11f, SUB, true)
        val top = ry0 + fs(11f) + 8f
        val listBottom = addY - 8f
        val checks = Finder.myChecks(draft())
        ruleScroll = ruleScroll.coerceIn(0f, ruleMax)
        beginClip(BX, top, BW, listBottom - top)
        wheels.add(Hit(BX, top, BW, listBottom - top, null) { d -> ruleScroll = (ruleScroll - d * 40f).coerceIn(0f, ruleMax) })
        var ry = top - ruleScroll
        if (cRules.isEmpty()) txt("No rules: anyone can join.", BX + 16f, ry + 16f, 12f, SUB)
        for ((i, r) in cRules.withIndex()) {
            if (ry + 40f >= top && ry <= listBottom) ruleRow(r, i, checks?.getOrNull(i), ry)
            ry += 46f
        }
        ruleMax = maxOf(0f, ry + ruleScroll - 6f - listBottom)
        if (rulesToEnd) { ruleScroll = ruleMax; rulesToEnd = false }
        endClip()

        if (cRules.size < reg.rulesMax) {
            val types = act.rules
            dropdown("addRule", "+ Add rule", BX, addY, 130f, 34f, types.map { reg.ruleLabels[it] ?: it }, -1, accent = true, up = true) {
                cRules.add(defRule(types[it])); rulesToEnd = true
            }
        }

        val status = recentStatus()
        if (mineHere != null) {
            box(BX, footY, BW, footH, 8f, ACC_BG, ACC)
            val where = if (act.hypixel) "for ${act.npc}'s Party Finder" else "on the FishMod board"
            val by = footY + 8f
            val dw = tw("Delist", 12f) + 24f
            val uw = tw("Update", 12f, true) + 24f
            val dx = BX + BW - 10f - dw
            val ux = dx - 8f - uw
            var lx = checkbox("Auto-kick", cAutoKick, BX + 10f, by, 34f, SOFT) { cAutoKick = !cAutoKick } + 12f
            if (!act.hypixel) lx = checkbox("Auto-accept", cAutoAccept, lx, by, 34f, SOFT) { cAutoAccept = !cAutoAccept } + 12f
            if (status != null) legacy(status, lx, by, 34f, 12f, ux - lx - 10f)
            else txtMid(fit("Live: ${mineHere.mode} · ${mineHere.members}/${mineHere.max} $where. Update applies edits.", ux - lx - 10f, 12f), lx, by, 34f, 12f, TEXT)
            val canUpdate = !posting && (act.roles.isEmpty() || cNeed.isNotEmpty())
            button("Update", ux, by, 34f, 12f, if (canUpdate) ACC else DIS_BG, if (canUpdate) ACC else DIS_BG, if (canUpdate) ON_ACC else SUB, bold = true, r = 7f, enabled = canUpdate) { post() }
            button("Delist", dx, by, 34f, 12f, BTN, BTN_BD, TEXT, r = 7f) { Finder.delist(null); resetCreate() }
            return
        }
        UiRecorder.fillRect(BX, footY, BW, 1f, LINE)
        val by = footY + 11f
        var fx = checkbox("Auto-kick people who don't meet these", cAutoKick, BX, by, 38f, SOFT) { cAutoKick = !cAutoKick } + 12f
        if (!act.hypixel) fx = checkbox("Auto-accept join requests", cAutoAccept, fx, by, 38f, SOFT) { cAutoAccept = !cAutoAccept } + 12f
        val label = if (act.hypixel) "Post rules" else "Post listing"
        val pw = tw(label, 13f, true) + 40f
        val pxr = BX + BW - pw
        val canPost = !posting && (act.roles.isEmpty() || cNeed.isNotEmpty())
        button(label, pxr, by, 38f, 13f, if (canPost) ACC else DIS_BG, if (canPost) ACC else DIS_BG, if (canPost) ON_ACC else SUB, bold = true, r = 8f, padX = 20f, enabled = canPost) { post() }
        val msg = status
            ?: if (act.roles.isNotEmpty() && cNeed.isEmpty()) "§cPick who you're looking for" else null
            ?: mine?.let { "Posting replaces your ${FinderRegistry.act(it.act)?.label ?: it.act} listing" }
        if (msg != null) legacy(msg, fx, by, 38f, 12f, pxr - fx - 12f)
    }

    private fun ruleRow(r: MRule, i: Int, check: RuleEngine.Check?, y: Float) {
        box(BX, y, BW, 40f, 7f, ROW, LINE)
        val cy = y + 6f
        txtMid(reg.ruleLabels[r.t] ?: r.t, BX + 8f, cy, 28f, 11f, SUB, true)
        var x = BX + 8f + 86f + 6f
        fun sym(s: String) { txtMid(s, x, cy, 28f, 12f, SUB); x += tw(s, 12f) + 6f }
        when (r.t) {
            "pb", "pbr" -> {
                if (r.t == "pb") x = dropdown("r$i.floor", r.floor, x, cy, 62f, 28f, reg.floors, reg.floors.indexOf(r.floor)) { r.floor = reg.floors[it] } + 6f
                else {
                    input("r$i.floors", r.floors.joinToString(","), x, cy, 110f, 28f, TEXT, false, "M5,M6,M7", 40, FLOOR_CHARS, 5f) { v ->
                        val picked = v.uppercase().split(',', ' ').map { it.trim() }.filter { it in reg.floors }.distinct().sortedBy { reg.floors.indexOf(it) }
                        if (picked.isNotEmpty()) { r.floors.clear(); r.floors.addAll(picked) }
                    }
                    x += 116f
                }
                x = dropdown("r$i.rank", r.rank, x, cy, 56f, 28f, reg.ranks, reg.ranks.indexOf(r.rank)) { r.rank = reg.ranks[it] } + 6f
                sym("≤")
                input("r$i.time", RuleEngine.fmt(r.maxSec), x, cy, 56f, 28f, TEXT, false, "5:30", 6, null, 5f) { v -> parseTime(v)?.let { r.maxSec = it } }
                x += 62f
            }
            "stat" -> {
                val labels = act.stats.map { reg.stats[it]?.label ?: it }
                x = dropdown("r$i.stat", reg.stats[r.stat]?.label ?: r.stat, x, cy, 170f, 28f, labels, act.stats.indexOf(r.stat)) {
                    r.stat = act.stats[it]; r.min = DEFAULT_MIN[r.stat] ?: 1.0
                } + 6f
                sym("≥")
                val max = reg.stats[r.stat]?.max ?: 1e12
                input("r$i.min", num(r.min), x, cy, 70f, 28f, TEXT, false, "0", 12, DIGITS, 5f) { v -> v.toDoubleOrNull()?.let { r.min = it.coerceIn(0.0, max) } }
                x += 76f
            }
            "cls" -> {
                x = dropdown("r$i.cls", r.cls, x, cy, 90f, 28f, reg.classes, reg.classes.indexOf(r.cls)) { r.cls = reg.classes[it] } + 6f
                sym("≥")
                input("r$i.min", num(r.min), x, cy, 70f, 28f, TEXT, false, "0", 4, DIGITS, 5f) { v -> v.toDoubleOrNull()?.let { r.min = it.coerceIn(0.0, 50.0) } }
                x += 76f
            }
            "item" -> {
                val labels = act.items.map(FinderRegistry::itemLabel)
                x = dropdown("r$i.item", FinderRegistry.itemLabel(r.item), x, cy, 170f, 28f, labels, act.items.indexOf(r.item)) { r.item = act.items[it] } + 6f
                val stars = listOf("Any ★") + (1..10).map { "★$it+" }
                x = dropdown("r$i.stars", stars[r.stars.coerceIn(0, 10)], x, cy, 70f, 28f, stars, r.stars) { r.stars = it } + 6f
            }
            "griffin" -> {
                val labels = reg.rarities.map { it.lowercase().replaceFirstChar { c -> c.uppercase() } + " or better" }
                x = dropdown("r$i.rarity", labels.getOrElse(reg.rarities.indexOf(r.rarity)) { r.rarity }, x, cy, 140f, 28f, labels, reg.rarities.indexOf(r.rarity)) { r.rarity = reg.rarities[it] } + 6f
            }
        }
        val rx = BX + BW - 8f - 28f
        button("x", rx, cy, 28f, 12f, BTN, BTN_BD, BAD_FG, r = 5f, minW = 28f, padX = 0f) { cRules.removeAt(i) }
        val (mark, bg, fg) = when (check?.state) {
            State.OK -> Triple("✓", OK_BG, OK_FG)
            State.FAIL -> Triple("✗", BAD_BG, BAD_FG)
            else -> Triple("?", UNK_BG, SOFT)
        }
        val you = fit("you $mark ${check?.detail ?: "loading"}", maxOf(40f, rx - 6f - x - 14f), 11f, true)
        val yw = tw(you, 11f, true) + 14f
        val th = fs(11f) + 6f
        UiRecorder.fillRoundedRect(rx - 6f - yw, cy + (28f - th) / 2f, yw, th, 5f, bg)
        txt(you, rx - 6f - yw + 7f, cy + (28f - th) / 2f + 3f, 11f, fg, true)
    }

    private fun drawDrop(d: Drop) {
        val n = d.options.size
        if (n == 0) return
        val vis = minOf(n, OPT_VISIBLE)
        val listH = vis * OPT_H + 7f
        val listW = maxOf(d.w, d.options.maxOf { tw(it, 12f) } + 4f + 10f + 10f + 8f + 10f + 4f + 8f)
        val canvasBottom = (vh - oy) / s
        val down = !d.up && d.y + d.h + 4f + listH <= canvasBottom - 4f
        val top = if (down) d.y + d.h + 4f else maxOf(4f - oy / s, d.y - 4f - listH)
        d.scroll = d.scroll.coerceIn(0, (n - vis).coerceAtLeast(0))
        d.ry = top; d.rw = listW; d.rh = listH
        UiRecorder.dropShadow(d.x, top + 10f, listW, listH, 8f, 28f, 0x8C000000.toInt())
        box(d.x, top, listW, listH, 8f, POP, LIST_BD)
        for (i in 0 until vis) {
            val idx = d.scroll + i
            val oy = top + 4f + i * OPT_H
            val on = idx == d.selected
            val hov = inside(mx, my, d.x + 4f, oy, listW - 8f, OPT_H - 1f)
            val bg = if (on) ACC_BG else if (hov) BTN_OPEN else 0
            if (bg != 0) UiRecorder.fillRoundedRect(d.x + 4f, oy, listW - 8f, OPT_H - 1f, 5f, bg)
            if (on) txtMid("✓", d.x + 14f, oy, OPT_H - 1f, 12f, ACC)
            txtMid(d.options[idx], d.x + 32f, oy, OPT_H - 1f, 12f, if (on) TEXT else SOFT)
        }
        if (n > vis) {
            val track = listH - 8f
            val bh = (track * vis / n).coerceAtLeast(16f)
            val bt = top + 4f + (track - bh) * d.scroll / (n - vis)
            UiRecorder.fillRoundedRect(d.x + listW - 9f, bt, 6f, bh, 3f, LIST_BD)
        }
    }

    private fun drawTip(lines: List<String>) {
        if (lines.isEmpty()) return
        val w = lines.maxOf { tw(it, 11f) } + 16f
        val lh = fs(11f) + 2f
        val h = lines.size * lh + 10f
        val x = (mx + 12f).coerceAtMost((vw - ox) / s - w - 4f)
        val y = (my + 12f).coerceAtMost((vh - oy) / s - h - 4f)
        box(x, y, w, h, 6f, POP, LIST_BD)
        lines.forEachIndexed { i, s -> txt(s, x + 8f, y + 5f + i * lh, 11f, TEXT) }
    }

    override fun paintUiOverlay() {
        UiRenderer.paint(this.width, this.height, UiScale.factor())
    }

    override fun isPauseScreen(): Boolean = false
}
