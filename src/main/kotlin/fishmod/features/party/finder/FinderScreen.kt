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
        const val SCRIM = 0x99000000.toInt()
        const val BG = 0xFF151515.toInt()
        const val BORDER = 0xFF2D2D2D.toInt()
        const val CARD = 0xFF1C1C1C.toInt()
        const val CARD_HOVER = 0xFF232323.toInt()
        const val GREEN = 0xFF55D66B.toInt()
        const val RED = 0xFFE05555.toInt()
        const val GREY = 0xFF8A8A8A.toInt()
        const val DISABLED = 0xFF5A5A5A.toInt()
        const val ROW_H = 32
        const val ITEM_H = 14
        const val PAD = 10
        const val BTN_H = 16
        val SORTS = listOf("Best match", "Newest", "Fullest")
        val DEFAULT_MIN = mapOf(
            "cata.level" to 40.0, "class.avg" to 40.0, "mp" to 1000.0, "sb.level" to 200.0, "secrets.total" to 10000.0,
            "kuudra.t5" to 50.0, "kuudra.t4" to 50.0, "kuudra.total" to 100.0, "skill.fishing" to 30.0, "fish.trophy" to 500.0,
            "fish.seaCreatures" to 5000.0, "diana.mobs" to 1000.0, "diana.inquis" to 20.0, "diana.burrows" to 1000.0,
            "mining.hotm" to 7.0, "mining.mineshafts" to 50.0, "mining.corpses" to 50.0, "bestiary.milestone" to 10.0,
            "slayer.level" to 7.0, "slayer.total" to 100.0, "skill.combat" to 30.0,
        )
        val COINS = Regex("^(\\d+(?:\\.\\d+)?)\\s*([km]?)$", RegexOption.IGNORE_CASE)
    }

    private class Hit(val x: Int, val y: Int, val w: Int, val h: Int, val act: (Int) -> Unit)

    private class Drop(
        val x: Int, val top: Int, val bottom: Int, val w: Int, val options: List<String>, val multi: Boolean, val up: Boolean,
        val checked: (Int) -> Boolean, val pick: (Int) -> Unit,
    ) { var scroll = 0; var ry = 0; var rh = 0 }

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
    private var drop: Drop? = null
    private var tip: List<String>? = null
    private var mx = 0
    private var my = 0
    private var vw = 0
    private var vh = 0
    private var px = 0
    private var py = 0
    private var pw = 0
    private var ph = 0

    private var fMode = ""
    private var fTier = 0
    private var fRole = ""
    private var fQualify = false
    private var fSort = 0
    private var scroll = 0
    private val expanded = HashSet<String>()

    private var cMode = ""
    private var cTier = 1
    private val cNeed = LinkedHashSet<String>()
    private var cNeedAuto = true
    private val cRules = ArrayList<MRule>()
    private var cAutoKick = false
    private var cAutoAccept = FishSettings.finderAutoAcceptDefault
    private var posting = false
    private lateinit var note: EditBox
    private lateinit var price: EditBox

    override fun init() {
        vw = (width / UiScale.factor()).toInt()
        vh = (height / UiScale.factor()).toInt()
        pw = (vw - 20).coerceAtMost(720)
        ph = (vh - 20).coerceAtMost(430)
        px = (vw - pw) / 2
        py = (vh - ph) / 2
        val first = !::note.isInitialized
        val oldNote = if (first) "" else note.value
        val oldPrice = if (first) "" else price.value
        note = EditBox(font, 0, 0, 200, BTN_H, Component.literal("Note")).apply { setMaxLength(reg.noteMax) }
        price = EditBox(font, 0, 0, 80, BTN_H, Component.literal("Price")).apply { setMaxLength(12) }
        if (first) switchAct(act.id) else { note.value = oldNote; price.value = oldPrice }
    }

    override fun removed() {
        Finder.viewing.remove(act.id)
        super.removed()
    }

    override fun onClose() {
        if (parent != null) Minecraft.getInstance().showScreen(parent) else super.onClose()
    }

    private fun switchAct(id: String) {
        Finder.viewing.remove(act.id)
        act = FinderRegistry.act(id) ?: return
        Finder.viewing.add(act.id)
        if (!act.hypixel) Finder.fetch(act.id)
        fMode = ""; fTier = 0; fRole = ""; scroll = 0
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
        note.value = m?.note ?: ""
        price.value = coins(m?.pricePerBoss ?: act.price(cMode, cTier))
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

    private fun currentMembers(): Int = if (PartyTools.isInParty()) PartyTools.getMemberUuids().size.coerceAtLeast(1) else 1

    private fun draft(): Listing {
        val slayer = act.tierCaps != null
        return Listing(
            act = act.id, mode = cMode,
            tier = if (slayer) cTier else null,
            pricePerBoss = if (slayer) parseCoins(price.value) else null,
            need = act.roles.filter { it in cNeed }, members = currentMembers(), max = act.max, note = note.value.trim(),
            rules = cRules.map { it.toRule() }, autoKick = cAutoKick, autoAccept = !act.hypixel && cAutoAccept,
        )
    }

    private fun post() {
        if (PartyTools.isInParty() && !PartyTools.amLeader()) { Finder.setStatus("§cOnly the party leader can post"); return }
        if (act.tierCaps != null && price.value.isNotBlank() && parseCoins(price.value) == null) { Finder.setStatus("§cPrice: write it like 500k or 1.5m"); return }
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

    private fun num(v: Double): String = if (v >= 1_000_000) "%.1fm".format(java.util.Locale.ROOT, v / 1_000_000) else if (v >= 10_000) "%.1fk".format(java.util.Locale.ROOT, v / 1_000) else v.toLong().toString()

    private fun step(v: Double): Double = Math.pow(10.0, Math.floor(Math.log10(v.coerceAtLeast(10.0))) - 1).coerceAtLeast(1.0)

    private fun age(created: Long): String {
        val s = (System.currentTimeMillis() / 1000 - created).coerceAtLeast(0)
        return if (s < 60) "${s}s" else if (s < 3600) "${s / 60}m" else "${s / 3600}h"
    }

    override fun mouseClicked(click: MouseButtonEvent, doubled: Boolean): Boolean {
        val x = UiScale.vx(click.x())
        val y = UiScale.vx(click.y())
        val btn = click.button()
        drop?.let { d ->
            if (ScreenTheme.inside(x, y, d.x, d.ry, d.w, d.rh)) {
                val i = d.scroll + (y - d.ry - 2) / ITEM_H
                if (i in d.options.indices) { d.pick(i); if (!d.multi) drop = null }
            } else drop = null
            return true
        }
        note.isFocused = false
        price.isFocused = false
        for (h in hits.asReversed()) if (ScreenTheme.inside(x, y, h.x, h.y, h.w, h.h)) { h.act(btn); return true }
        return super.mouseClicked(click, doubled)
    }

    override fun mouseScrolled(mouseX: Double, mouseY: Double, horizontalAmount: Double, verticalAmount: Double): Boolean {
        val dir = if (verticalAmount > 0) 1 else if (verticalAmount < 0) -1 else return true
        drop?.let { d -> d.scroll = (d.scroll - dir).coerceAtLeast(0); return true }
        val x = UiScale.vx(mouseX)
        val y = UiScale.vx(mouseY)
        for (w in wheels.asReversed()) if (ScreenTheme.inside(x, y, w.x, w.y, w.w, w.h)) { w.act(dir); return true }
        scroll = (scroll - dir).coerceAtLeast(0)
        return true
    }

    private fun focusedBox(): EditBox? = if (note.isFocused) note else if (price.isFocused) price else null

    override fun keyPressed(input: KeyEvent): Boolean {
        if (input.key() == GLFW.GLFW_KEY_ESCAPE && drop != null) { drop = null; return true }
        val box = focusedBox()
        if (box != null && input.key() != GLFW.GLFW_KEY_ESCAPE) { box.keyPressed(input); return true }
        return super.keyPressed(input)
    }

    override fun charTyped(input: CharacterEvent): Boolean {
        focusedBox()?.charTyped(input)
        return true
    }

    override fun extractRenderState(ctx: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, delta: Float) {
        try { renderAll(UiScale.vx(mouseX), UiScale.vx(mouseY)) } catch (e: Exception) { FishDiag.fail("FinderScreen.1", "finder screen render failed", e) }
        super.extractRenderState(ctx, mouseX, mouseY, delta)
    }

    private fun renderAll(mouseX: Int, mouseY: Int) {
        mx = mouseX; my = mouseY
        hits.clear(); wheels.clear(); tip = null
        UiRecorder.clear()
        UiRecorder.fillRect(0f, 0f, vw.toFloat(), vh.toFloat(), SCRIM)
        UiRecorder.dropShadow(px.toFloat(), py.toFloat(), pw.toFloat(), ph.toFloat(), 10f, 16f, 0x70000000)
        ScreenTheme.nPanel(px, py, px + pw, py + ph, 10, BG, BORDER)
        UiRecorder.fillRect((px + 10).toFloat(), py.toFloat(), (pw - 20).toFloat(), 2f, ScreenTheme.ACCENT)
        header()
        var y = py + 34
        if (Finder.inFoundParty()) y = partyBar(y)
        if (Finder.status.isNotEmpty() && System.currentTimeMillis() - Finder.statusAt < 10_000L) {
            ScreenTheme.nLegacyText(Finder.status, px + PAD, y, ScreenTheme.TEXT_COLOR, 7f)
            y += 12
        }
        if (tab == 0) browse(y) else create(y)
        drop?.let(::drawDrop)
        tip?.let(::drawTip)
    }

    private fun hover(x: Int, y: Int, w: Int, h: Int) = drop == null && ScreenTheme.inside(mx, my, x, y, w, h)

    private fun label(s: String, x: Int, y: Int, color: Int = ScreenTheme.SUBTEXT_COLOR, size: Float = 6.5f) =
        UiRecorder.text(s, x.toFloat(), y.toFloat(), size, color)

    private fun button(s: String, x: Int, y: Int, w: Int, accent: Boolean = false, enabled: Boolean = true, anyButton: Boolean = false, onClick: (Int) -> Unit): Int {
        val hov = enabled && hover(x, y, w, BTN_H)
        if (accent && enabled) ScreenTheme.nRoundedRect(x, y, w, BTN_H, BTN_H / 2, if (hov) ScreenTheme.ACCENT_HOVER else ScreenTheme.ACCENT)
        else ScreenTheme.nRoundedRectRing(x, y, w, BTN_H, BTN_H / 2, 1, if (hov) CARD_HOVER else CARD, BORDER)
        val size = 7f
        val col = if (!enabled) DISABLED else if (accent) ScreenTheme.onAccent() else if (hov) ScreenTheme.TEXT_COLOR else ScreenTheme.SUBTEXT_COLOR
        val text = fit(s, w - 8, size)
        UiRecorder.textBold(text, x + (w - UiRecorder.textWidth(text, size)) / 2f, y + (BTN_H - size) / 2f, size, col)
        if (enabled) hits.add(Hit(x, y, w, BTN_H) { b -> if (b == 0 || anyButton) onClick(b) })
        return x + w
    }

    private fun dropButton(text: String, x: Int, y: Int, w: Int, options: List<String>, multi: Boolean = false, up: Boolean = false,
                           checked: (Int) -> Boolean = { false }, pick: (Int) -> Unit): Int =
        button("$text ▾", x, y, w) { drop = Drop(x, y, y + BTN_H, w.coerceAtLeast(110), options, multi, up, checked, pick) }

    private fun chip(s: String, on: Boolean, x: Int, y: Int, click: () -> Unit): Int =
        button(s, x, y, UiRecorder.textWidth(s, 7f).toInt() + 16, accent = on) { click() }

    private fun toggle(s: String, on: Boolean, x: Int, y: Int, click: () -> Unit): Int {
        val w = 18 + UiRecorder.textWidth(s, 7f).toInt()
        ScreenTheme.nRoundedRectRing(x, y + 3, 10, 10, 3, 1, if (on) ScreenTheme.ACCENT else CARD, BORDER)
        if (on) label("✓", x + 2, y + 4, ScreenTheme.onAccent(), 7f)
        label(s, x + 14, y + 4, if (hover(x, y, w, BTN_H)) ScreenTheme.TEXT_COLOR else ScreenTheme.SUBTEXT_COLOR, 7f)
        hits.add(Hit(x, y, w, BTN_H) { if (it == 0) click() })
        return x + w
    }

    private fun stepper(s: String, x: Int, y: Int, w: Int, change: (Int, Boolean) -> Unit): Int {
        val end = button(s, x, y, w, anyButton = true) { b -> change(if (b == 1) -1 else 1, Minecraft.getInstance().hasShiftDown()) }
        wheels.add(Hit(x, y, w, BTN_H) { d -> change(d, Minecraft.getInstance().hasShiftDown()) })
        if (hover(x, y, w, BTN_H)) tip = listOf("Click to raise, right-click to lower, or scroll", "Hold Shift for bigger steps")
        return end
    }

    private fun field(box: EditBox, x: Int, y: Int, w: Int) {
        box.x = x
        box.y = y
        box.width = w
        ScreenTheme.nTextField(box, box.isFocused, x, y, w, BTN_H)
        hits.add(Hit(x, y, w, BTN_H) { note.isFocused = box === note; price.isFocused = box === price })
    }

    private fun fit(s: String, maxW: Int, size: Float): String {
        if (UiRecorder.textWidth(s, size) <= maxW) return s
        var n = s.length
        while (n > 0 && UiRecorder.textWidth(s.substring(0, n) + "..", size) > maxW) n--
        return s.substring(0, n) + ".."
    }

    private fun header() {
        UiRecorder.textBold("FishMod Finder", (px + PAD).toFloat(), (py + 12).toFloat(), 9f, ScreenTheme.TEXT_COLOR)
        var x = px + PAD + 96
        val acts = reg.acts
        x = dropButton(act.label, x, py + 9, 110, acts.map { if (it.hypixel) "${it.label} (${it.npc})" else it.label }) { switchAct(acts[it].id) } + 10
        x = button("Browse", x, py + 9, 60, accent = tab == 0) { tab = 0 } + 4
        button("Create", x, py + 9, 60, accent = tab == 1) { tab = 1 }
        button("✕", px + pw - PAD - BTN_H, py + 9, BTN_H) { onClose() }
    }

    private fun partyBar(y: Int): Int {
        ScreenTheme.nRoundedRect(px + PAD, y, pw - PAD * 2, 20, 6, CARD)
        label("In ${Finder.joinedLeader}'s party · ${PartyTools.getMemberUuids().size} members", px + PAD + 8, y + 6, ScreenTheme.TEXT_COLOR, 7f)
        button("Leave party", px + pw - PAD - 82, y + 2, 78) { Finder.leaveParty() }
        return y + 26
    }

    private fun qualifies(l: Listing): Boolean? = Finder.myChecks(l)?.let(RuleEngine::passes)

    private fun pass(l: Listing): Boolean {
        if (fMode.isNotEmpty() && l.mode != fMode) return false
        if (fTier > 0 && l.tier != fTier) return false
        if (fRole.isNotEmpty() && fRole !in l.need) return false
        if (fQualify && qualifies(l) != true) return false
        return true
    }

    private fun sorted(rows: List<Listing>): List<Listing> = when (fSort) {
        1 -> rows.sortedByDescending { it.created }
        2 -> rows.sortedByDescending { it.members }
        else -> rows.sortedWith(compareByDescending<Listing> { qualifies(it) == true }.thenByDescending { it.members }.thenByDescending { it.created })
    }

    private fun browse(y0: Int) {
        var y = y0
        if (act.hypixel) {
            val s = "${act.label} parties are listed by Hypixel: open the Party Finder at ${act.npc}."
            label(s, px + PAD, y + 4, ScreenTheme.TEXT_COLOR, 7f)
            if (hover(px + PAD, y, UiRecorder.textWidth(s, 7f).toInt(), 14)) tip = listOf(
                "Post your FishMod rules in Create first,",
                "then create the group in Hypixel's menu.",
                "Auto-kick checks everyone who joins against your rules.",
            )
            return
        }
        var x = px + PAD
        if (act.modes.size > 1) x = dropButton("${act.modeLabel}: ${fMode.ifEmpty { "Any" }}", x, y, 150, listOf("Any") + act.modes) { fMode = if (it == 0) "" else act.modes[it - 1] } + 6
        if (act.tierCaps != null) x = dropButton("Tier: ${if (fTier == 0) "Any" else "T$fTier"}", x, y, 70, listOf("Any") + (1..5).map { "T$it" }) { fTier = it } + 6
        if (act.roles.isNotEmpty()) x = dropButton("Looking for: ${fRole.ifEmpty { "Any" }}", x, y, 120, listOf("Any") + act.roles) { fRole = if (it == 0) "" else act.roles[it - 1] } + 6
        x = toggle("Only ones I qualify for", fQualify, x, y) { fQualify = !fQualify } + 8
        dropButton("Sort: ${SORTS[fSort]}", x, y, 110, SORTS) { fSort = it }
        button(if (Finder.isFetching(act.id)) "..." else "Refresh", px + pw - PAD - 60, y, 60) { Finder.fetch(act.id) }
        y += 24
        val rows = sorted(Finder.listings.values.filter { it.act == act.id && pass(it) })
        if (rows.isEmpty()) {
            label(if (Finder.isFetching(act.id)) "Loading..." else "No listings match. Make one in Create.", px + PAD, y + 4, ScreenTheme.SUBTEXT_COLOR, 7f)
            return
        }
        scroll = scroll.coerceIn(0, rows.size - 1)
        val bottom = py + ph - PAD
        var shown = 0
        for (l in rows.drop(scroll)) {
            val h = ROW_H + if (l.id in expanded) 4 + 11 * l.rules.size.coerceAtLeast(1) else 0
            if (y + h > bottom) break
            row(l, y, h)
            y += h + 4
            shown++
        }
        if (scroll + shown < rows.size || scroll > 0) label("${scroll + 1}-${scroll + shown} of ${rows.size} · scroll for more", px + pw - PAD - 150, py + ph - PAD + 1, GREY, 6f)
    }

    private fun modeText(l: Listing): String = buildString {
        append(l.mode)
        l.tier?.let { append(" T$it") }
        l.pricePerBoss?.takeIf { it > 0 }?.let { append(" · ${coins(it)}/boss") }
    }

    private fun stateColor(s: State?) = when (s) { State.OK -> GREEN; State.FAIL -> RED; else -> GREY }
    private fun stateMark(s: State?) = when (s) { State.OK -> "✓"; State.FAIL -> "✗"; else -> "?" }

    private fun row(l: Listing, y: Int, h: Int) {
        val x = px + PAD
        val w = pw - PAD * 2
        ScreenTheme.nRoundedRect(x, y, w, h, 6, if (hover(x, y, w, h)) CARD_HOVER else CARD)
        hits.add(Hit(x, y, w, h) { if (it == 0 && !expanded.add(l.id)) expanded.remove(l.id) })
        UiRecorder.textBold(fit(fishmod.cosmetic.RemoteNicks.plainFor(l.leader.name), (w * 0.25).toInt(), 7.5f), (x + 8).toFloat(), (y + 6).toFloat(), 7.5f, ScreenTheme.TEXT_COLOR)
        if (l.note.isNotBlank()) label(fit(l.note, (w * 0.25).toInt(), 6.5f), x + 8, y + 19)
        val c1 = x + (w * 0.27).toInt()
        label(fit(modeText(l), (w * 0.24).toInt(), 7f), c1, y + 6, ScreenTheme.TEXT_COLOR, 7f)
        if (l.need.isNotEmpty()) label(fit("Looking for: " + l.need.joinToString(", "), (w * 0.24).toInt(), 6.5f), c1, y + 19)
        val checks = Finder.myChecks(l)
        var cx = x + (w * 0.52).toInt()
        val chipEnd = x + w - 150
        var hidden = 0
        l.rules.forEachIndexed { i, r ->
            val st = checks?.getOrNull(i)?.state
            val s = stateMark(st) + " " + RuleEngine.label(r)
            val cw = UiRecorder.textWidth(s, 6.5f).toInt() + 8
            if (cx + cw > chipEnd) { hidden++; return@forEachIndexed }
            val col = stateColor(st)
            ScreenTheme.nRoundedRect(cx, y + 5, cw, 11, 5, (col and 0x00FFFFFF) or 0x33000000)
            label(s, cx + 4, y + 7, col)
            cx += cw + 4
        }
        if (hidden > 0) label("+$hidden", cx, y + 7, GREY)
        val fill = if (l.members >= l.max) RED else if (l.members >= l.max - 1) 0xFFE0C040.toInt() else GREEN
        label("${l.members}/${l.max}", x + w - 140, y + 6, fill, 7f)
        label(age(l.created), x + w - 140, y + 19)
        joinButton(l, checks, x + w - 88, y + 8)
        if (l.id in expanded) {
            var ry = y + ROW_H
            if (l.rules.isEmpty()) label("No rules: anyone can join.", x + 8, ry)
            l.rules.forEachIndexed { i, r ->
                val c = checks?.getOrNull(i)
                label("${stateMark(c?.state)} ${RuleEngine.label(r)}  ·  ${c?.detail ?: "loading your stats"}", x + 8, ry, stateColor(c?.state))
                ry += 11
            }
        }
    }

    private fun joinButton(l: Listing, checks: List<RuleEngine.Check>?, x: Int, y: Int) {
        val w = 80
        when {
            l.leader.uuid == Finder.me() -> button("Yours", x, y, w, enabled = false) {}
            Finder.requested?.id == l.id -> button("Asked...", x, y, w, enabled = false) {}
            l.members >= l.max -> button("Full", x, y, w, enabled = false) {}
            checks == null -> button("...", x, y, w, enabled = false) {}
            !RuleEngine.passes(checks) -> {
                button("Can't join", x, y, w, enabled = false) {}
                if (hover(x, y, w, BTN_H)) tip = checks.filter { !it.ok }.map { "${stateMark(it.state)} ${it.detail}" }
            }
            else -> button("Join", x, y, w, accent = true) { Finder.requestJoin(l) }
        }
    }

    private fun create(y0: Int) {
        var y = y0
        val x0 = px + PAD
        var x = x0
        if (act.modes.size > 1) x = dropButton("${act.modeLabel}: $cMode", x, y, 170, act.modes) {
            cMode = act.modes[it]; clampTier(); price.value = coins(act.price(cMode, cTier))
        } + 8
        if (act.tierCaps != null) {
            val cap = act.tierCap(cMode).coerceAtLeast(1)
            x = dropButton("Tier: T$cTier", x, y, 70, (1..cap).map { "T$it" }) { cTier = it + 1; price.value = coins(act.price(cMode, cTier)) } + 8
            label("Price per boss", x, y + 5); x += 58
            field(price, x, y, 70)
            if (price.value.isEmpty() && !price.isFocused) label("e.g. 1.5m", x + 4, y + 5, DISABLED)
        }
        if (act.modes.size > 1 || act.tierCaps != null) y += 22
        if (act.roles.isNotEmpty()) {
            label("Looking for", x0, y + 5)
            x = x0 + 58
            for (r in act.roles) x = chip(r, r in cNeed, x, y) {
                if (act.multiRole) { cNeedAuto = false; if (!cNeed.remove(r)) cNeed.add(r) } else { cNeed.clear(); cNeed.add(r) }
            } + 4
            if (act.multiRole) {
                x = button("Reset to auto", x + 6, y, 84) { cNeedAuto = true; autoNeed() } + 6
                if (hover(x - 84, y, 84, BTN_H)) tip = listOf("Auto picks every class except yours")
                if (cNeedAuto) label("auto", x, y + 5)
            }
            y += 22
        }
        label("Note", x0, y + 5)
        field(note, x0 + 58, y, 240)
        label("${note.value.length}/${reg.noteMax}", x0 + 304, y + 5)
        y += 24
        label("Rules", x0, y)
        y += 12
        val bottomBar = py + ph - PAD - BTN_H
        for ((i, r) in cRules.withIndex()) {
            if (y + 18 > bottomBar - 24) break
            ruleRow(r, i, x0, y)
            y += 20
        }
        if (cRules.isEmpty()) { label("No rules yet: anyone can join.", x0, y + 3); y += 16 }
        if (cRules.size < reg.rulesMax) {
            val types = act.rules
            dropButton("+ Add rule", x0, y + 2, 90, types.map { reg.ruleLabels[it] ?: it }, up = true) { cRules.add(defRule(types[it])) }
        }

        var bx = x0
        bx = toggle("Auto-kick", cAutoKick, bx, bottomBar) { cAutoKick = !cAutoKick } + 12
        if (hover(x0, bottomBar, bx - x0, BTN_H)) tip = listOf("Kick anyone who joins and fails a rule", "Only while you lead the party")
        if (!act.hypixel) {
            label("Join mode", bx, bottomBar + 5); bx += 46
            bx = chip("I accept", !cAutoAccept, bx, bottomBar) { cAutoAccept = false } + 4
            chip("Auto-accept", cAutoAccept, bx, bottomBar) { cAutoAccept = true }
        }
        val mine = Finder.mine
        val canPost = !posting && (act.roles.isEmpty() || cNeed.isNotEmpty())
        val rx = px + pw - PAD - 90
        button(if (mine?.act == act.id) "Update" else "Post", rx, bottomBar, 90, accent = true, enabled = canPost) { post() }
        if (mine != null) {
            button("Delist", rx - 70, bottomBar, 64) { Finder.delist(null); resetCreate() }
            if (mine.act != act.id) label("Posting replaces your ${FinderRegistry.act(mine.act)?.label ?: mine.act} listing", rx - 250, bottomBar - 12, GREY)
        }
    }

    private fun ruleRow(r: MRule, i: Int, x0: Int, y: Int) {
        ScreenTheme.nRoundedRect(x0, y, pw - PAD * 2, 18, 5, CARD)
        label(reg.ruleLabels[r.t] ?: r.t, x0 + 6, y + 5, ScreenTheme.TEXT_COLOR, 7f)
        var x = x0 + 84
        val by = y + 1
        when (r.t) {
            "pb", "pbr" -> {
                x = if (r.t == "pb") dropButton(r.floor, x, by, 50, reg.floors) { r.floor = reg.floors[it] } + 4
                else dropButton(r.floors.joinToString(","), x, by, 120, reg.floors, multi = true, checked = { reg.floors[it] in r.floors }) {
                    val f = reg.floors[it]
                    if (f in r.floors) { if (r.floors.size > 1) r.floors.remove(f) } else r.floors.add(f)
                    r.floors.sortBy { reg.floors.indexOf(it) }
                } + 4
                x = button(r.rank, x, by, 30) { r.rank = if (r.rank == "S+") "S" else "S+" } + 4
                stepper("≤ " + RuleEngine.fmt(r.maxSec), x, by, 70) { d, big -> r.maxSec = (r.maxSec + d * (if (big) 30 else 5)).coerceIn(5, 3600) }
            }
            "stat" -> {
                x = dropButton(reg.stats[r.stat]?.label ?: r.stat, x, by, 160, act.stats.map { reg.stats[it]?.label ?: it }) {
                    r.stat = act.stats[it]; r.min = DEFAULT_MIN[r.stat] ?: 1.0
                } + 4
                val max = reg.stats[r.stat]?.max ?: 1e9
                stepper("≥ " + num(r.min), x, by, 80) { d, big -> r.min = (r.min + d * step(r.min) * (if (big) 10 else 1)).coerceIn(0.0, max) }
            }
            "cls" -> {
                x = dropButton(r.cls, x, by, 80, reg.classes) { r.cls = reg.classes[it] } + 4
                stepper("≥ ${r.min.toInt()}", x, by, 60) { d, big -> r.min = (r.min + d * (if (big) 5 else 1)).coerceIn(0.0, 50.0) }
            }
            "item" -> {
                x = dropButton(FinderRegistry.itemLabel(r.item), x, by, 170, act.items.map(FinderRegistry::itemLabel)) { r.item = act.items[it] } + 4
                stepper(if (r.stars > 0) "≥ ★${r.stars}" else "any ★", x, by, 60) { d, _ -> r.stars = (r.stars + d).coerceIn(0, 10) }
            }
            "griffin" -> dropButton(r.rarity.lowercase().replaceFirstChar { it.uppercase() } + " or better", x, by, 140, reg.rarities) { r.rarity = reg.rarities[it] }
        }
        button("✕", x0 + pw - PAD * 2 - 20, by, BTN_H) { cRules.removeAt(i) }
    }

    private fun drawDrop(d: Drop) {
        val visible = minOf(d.options.size, 300 / ITEM_H, (vh - 8) / ITEM_H).coerceAtLeast(1)
        val h = visible * ITEM_H + 4
        val down = !d.up && d.bottom + 1 + h <= vh - 4
        val top = if (down) d.bottom + 1 else (d.top - h - 1).coerceAtLeast(4)
        d.scroll = d.scroll.coerceIn(0, d.options.size - visible)
        d.ry = top
        d.rh = h
        ScreenTheme.nRoundedRectRing(d.x, top, d.w, h, 5, 1, ScreenTheme.SOLID_PANEL, BORDER)
        for (i in 0 until visible) {
            val idx = d.scroll + i
            val iy = top + 2 + i * ITEM_H
            if (ScreenTheme.inside(mx, my, d.x, iy, d.w, ITEM_H)) ScreenTheme.nRect(d.x + 2, iy, d.w - 4, ITEM_H, CARD_HOVER)
            val on = d.checked(idx)
            val mark = if (d.multi) (if (on) "✓ " else "   ") else ""
            label(fit(mark + d.options[idx], d.w - 10, 7f), d.x + 6, iy + 3, if (on) ScreenTheme.ACCENT else ScreenTheme.TEXT_COLOR, 7f)
        }
        if (d.options.size > visible) {
            val bh = (h * visible / d.options.size).coerceAtLeast(8)
            val bt = top + (h - bh) * d.scroll / (d.options.size - visible)
            ScreenTheme.nRect(d.x + d.w - 3, bt, 2, bh, 0xFF555555.toInt())
        }
    }

    private fun drawTip(lines: List<String>) {
        if (lines.isEmpty()) return
        val size = 6.5f
        val w = lines.maxOf { UiRecorder.textWidth(it, size) }.toInt() + 10
        val h = lines.size * 10 + 6
        val x = (mx + 10).coerceAtMost(vw - w - 4)
        val y = (my + 10).coerceAtMost(vh - h - 4)
        ScreenTheme.nRoundedRectRing(x, y, w, h, 4, 1, ScreenTheme.SOLID_PANEL, BORDER)
        lines.forEachIndexed { i, s -> label(s, x + 5, y + 4 + i * 10, ScreenTheme.TEXT_COLOR, size) }
    }

    override fun paintUiOverlay() {
        UiRenderer.paint(this.width, this.height, UiScale.factor())
    }

    override fun isPauseScreen(): Boolean = false
}
