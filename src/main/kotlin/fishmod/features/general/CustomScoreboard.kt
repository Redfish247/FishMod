package fishmod.features.general

import fishmod.utils.TextStrip

import fishmod.utils.debug.FishDiag
import fishmod.utils.MayorApi
import fishmod.utils.SidebarCache
import fishmod.utils.SkyblockLocation
import fishmod.utils.TabListCache
import fishmod.utils.config.values.FishSettings
import net.minecraft.ChatFormatting
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.FormattedText
import net.minecraft.network.chat.Style
import net.minecraft.network.chat.TextColor
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Optional
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

object CustomScoreboard {

    private val PET_LEVEL_PREFIX = Regex("""^\[\d+] """)

    private const val LINE_H = 9
    private const val TITLE_H = 11
    private const val CACHE_TTL_MS = 250L
    private val BLANK: Component = Component.empty()

    private val HEADER = Regex("""^(\d{2}/\d{2}/\d{2})\s*(.*)$""")
    private val LOCATION = Regex("""^\s*(§.)*\s*[⏣фൠ-]""")
    private val PURSE = Regex("""^(Purse|Piggy):\s*(.+)$""")
    private val BITS = Regex("""^Bits:\s*([\d,.]+)""")
    private val MOTES = Regex("""^Motes:\s*([\d,.]+)""")
    private val POWDER = Regex("""^\s*(Mithril|Gemstone|Glacite)(?: Powder)?:\s*([\d,]+)""")
    private val GUESTS = Regex("""\(\d+/\d+\)\s*$""")
    private val PLOT = Regex("""^Plot\s*-""")
    private val EVENT = Regex("""^(Traveling Zoo|Spooky Festival|Fishing Festival|Mining Fiesta|New Year Celebration|Season of Jerry|Election|Dark Auction|Cult of the Fallen Star|Hoppity's Hunt|Jacob's Contest)\b""", RegexOption.IGNORE_CASE)
    private val PEST_COUNT = Regex("""^\S{0,3}\s*\(\d+/\d+\)\s*$""")
    private val PARTY = Regex("""^Party \((\d+)\)""")
    private val IRL = DateTimeFormatter.ofPattern("h:mm a")
    private val MINING = setOf(SkyblockLocation.DWARVEN_MINES, SkyblockLocation.CRYSTAL_HOLLOWS, SkyblockLocation.MINESHAFT)
    private val OTHER_CURRENCIES = setOf(
        ScoreboardSection.BANK, ScoreboardSection.COPPER, ScoreboardSection.BRASS, ScoreboardSection.SOWDUST, ScoreboardSection.HEAT,
        ScoreboardSection.COLD, ScoreboardSection.NORTH_STARS, ScoreboardSection.SOULFLOW,
    )

    private class Raw(val c: Component, val s: String)

    private class Built(val title: Component, val lines: List<Component>, val footer: Component?, val width: Int) {
        val top: Int get() = if (FishSettings.sbSectionTitle) TITLE_H else 2
        val totalH: Int get() = top + (lines.size + (if (footer != null) (if (lines.isEmpty()) 1 else 2) else 0)) * LINE_H + 2
    }

    private var builtAt = 0L
    private var builtVersion = -1
    private var cur = Built(BLANK, emptyList(), null, 0)

    private const val SHRINK_DELAY_MS = 3000L
    private var stableW = 0
    private var narrowSince = 0L
    private var widthLoc: Any? = null

    private fun stableWidth(w: Int, now: Long): Int {
        val loc = SkyblockLocation.getCurrentLocation()
        if (loc != widthLoc) { widthLoc = loc; stableW = w; narrowSince = 0L; return w }
        if (w >= stableW) { stableW = w; narrowSince = 0L }
        else if (narrowSince == 0L) narrowSince = now
        else if (now - narrowSince >= SHRINK_DELAY_MS) { stableW = w; narrowSince = 0L }
        return stableW
    }

    private fun bgColor(): Int {
        val pct = max(0, min(100, FishSettings.customScoreboardOpacity))
        return (pct * 2.55).roundToInt() shl 24
    }

    @JvmStatic
    fun render(ctx: GuiGraphicsExtractor, screenW: Int) {
        try {
            renderInner(ctx, screenW)
            fishmod.utils.rendering.FishHudLayer.markDrawn("Custom Scoreboard")
        } catch (e: Exception) {
            FishDiag.fail("CustomScoreboard.1", "custom scoreboard render failed (${cur.lines.size} cached lines)", e)
        }
    }

    private fun measure(tr: net.minecraft.client.gui.Font, b: Built): Int {
        var w = if (FishSettings.sbSectionTitle) tr.width(b.title) else 0
        for (l in b.lines) w = max(w, tr.width(l))
        b.footer?.let { w = max(w, tr.width(it)) }
        return w + 3
    }

    private fun drawBoard(ctx: GuiGraphicsExtractor, tr: net.minecraft.client.gui.Font, b: Built, x1: Int, y0: Int, gs: Int) {
        val x2 = x1 + b.width
        val totalH = b.totalH
        val img = FishSettings.customScoreboardImage.takeIf { it.isNotEmpty() }?.let { fishmod.features.dungeon.map.MapImageLoader.getImageId(it) }
        if (img != null) {
            val tint = (FishSettings.customScoreboardImageAlpha.coerceIn(0, 255) shl 24) or 0xFFFFFF
            ctx.blit(net.minecraft.client.renderer.RenderPipelines.GUI_TEXTURED, img, x1 - 2, y0, 0.0f, 0.0f, b.width + 4, totalH, b.width + 4, totalH, tint)
        } else {
            ctx.pose().pushMatrix()
            ctx.pose().scale(1f / gs, 1f / gs)
            fishmod.features.ScreenTheme.roundedRect(ctx, (x1 - 2) * gs, y0 * gs, (b.width + 4) * gs, totalH * gs, FishSettings.customScoreboardRadius * gs, bgColor())
            ctx.pose().popMatrix()
        }
        if (FishSettings.sbSectionTitle) ctx.centeredText(tr, b.title, (x1 + x2) / 2, y0 + 1, 0xFFFFFFFF.toInt())
        var y = y0 + b.top
        for (l in b.lines) {
            if (l !== BLANK) ctx.text(tr, if (l === POWDER_TITLE) powderTitle() else l, x1 + 1, y, 0xFFFFFFFF.toInt(), true)
            y += LINE_H
        }
        b.footer?.let { ctx.text(tr, it, x1 + 1, if (b.lines.isEmpty()) y else y + LINE_H, 0xFFFFFFFF.toInt(), true) }
    }

    private fun exampleRaw(): List<Raw> = listOf(
        "§711/09/26  §8m12A" to "11/09/26  m12A",
        "§fWinter 9th" to "Winter 9th",
        "§712:00am" to "12:00am",
        "§7⏣ §aYour Island" to "⏣ Your Island",
        "§fPurse: §61,234,567" to "Purse: 1,234,567",
        "§fBits: §b1,024" to "Bits: 1,024",
        "§fGems: §a120" to "Gems: 120",
        "Bank: §650M" to "Bank: 50M",
        "" to "",
        "Slayer Quest" to "Slayer Quest",
        "§4Revenant Horror IV" to "Revenant Horror IV",
        "§7(§e1,234§7/§c2,400§7) Combat XP" to "(1,234/2,400) Combat XP",
        "" to "",
        "Objective" to "Objective",
        "§eTalk to Elizabeth" to "Talk to Elizabeth",
        "§ewww.hypixel.net" to "www.hypixel.net",
    ).map { Raw(Component.literal(it.first), it.second) }

    private fun exLevel(): Component {
        val style = if (FishSettings.prestigeColorsEnabled)
            Style.EMPTY.withColor(TextColor.fromRgb(fishmod.cosmetic.prestige.PrestigeLevelColors.rgb(287)))
            else Style.EMPTY.withColor(ChatFormatting.AQUA)
        return Component.literal("Level: ").withStyle(ChatFormatting.WHITE).append(Component.literal("287").withStyle(style))
    }
    private fun exPowder(): List<Component> = listOf(
        POWDER_TITLE, Component.literal(" §7- §fMithril: §a1,234,567"),
        Component.literal(" §7- §fGemstone: §d2,345,678"), Component.literal(" §7- §fGlacite: §b345,678"),
    )
    private fun exMayor(minister: Boolean): List<Component> = buildList {
        if (!minister && FishSettings.sbSectionMayor) addAll(listOf(Component.literal("§6Diana §7(3d 4h)"), Component.literal(" §8- §eMythological Ritual"), Component.literal(" §8- §ePet XP Buff")))
        if (minister && FishSettings.sbSectionMinister) addAll(listOf(Component.literal("§2Paul"), Component.literal(" §8- §eEZPZ")))
    }
    private fun exParty(): List<Component> = listOf(
        Component.literal("§9Party §7(3)"), Component.literal(" §7- §bPlayerOne"), Component.literal(" §7- §aPlayerTwo"),
    )

    private var pvAt = 0L
    private var pv: Built? = null

    private fun preview(): Built {
        val now = System.currentTimeMillis()
        pv?.let { if (now - pvAt < 200L) return it }
        val mc = Minecraft.getInstance()
        val b0 = build(mc, Component.literal("§e§lSKYBLOCK"), exampleRaw(), ex = true)
        val b = Built(b0.title, b0.lines, b0.footer, measure(mc.font, b0))
        pv = b
        pvAt = now
        return b
    }

    @JvmStatic
    fun previewBoxW(): Int = preview().width + 4

    @JvmStatic
    fun previewBoxX(): Int {
        val sw = Minecraft.getInstance().window.guiScaledWidth
        val a = FishSettings.customScoreboardAnchor
        val right = when {
            a.endsWith("Left") -> preview().width + 3
            a.endsWith("Right") || FishSettings.customScoreboardHudX < 0 -> sw - 3
            else -> min(FishSettings.customScoreboardHudX, sw - 3)
        }
        return right + 2 - previewBoxW()
    }

    @JvmStatic
    fun previewBoxY(): Int {
        val sh = Minecraft.getInstance().window.guiScaledHeight
        val a = FishSettings.customScoreboardAnchor
        return when {
            a.startsWith("Top") -> 3
            a.startsWith("Middle") -> (sh - preview().totalH) / 2
            a.startsWith("Bottom") -> sh - preview().totalH - 3
            else -> FishSettings.customScoreboardHudY
        }
    }

    @JvmStatic
    fun setPreviewBoxX(v: Int) {
        if (v == previewBoxX()) return
        if (FishSettings.customScoreboardAnchor != "Custom") { FishSettings.customScoreboardHudY = previewBoxY(); FishSettings.customScoreboardAnchor = "Custom" }
        val sw = Minecraft.getInstance().window.guiScaledWidth
        val right = v + previewBoxW() - 2
        FishSettings.customScoreboardHudX = if (right >= sw - 5) -1 else right
    }

    @JvmStatic
    fun setPreviewBoxY(v: Int) {
        if (v == previewBoxY()) return
        if (FishSettings.customScoreboardAnchor != "Custom") { setAnchorCustomKeepX() }
        FishSettings.customScoreboardHudY = v
    }

    private fun setAnchorCustomKeepX() {
        val sw = Minecraft.getInstance().window.guiScaledWidth
        val right = previewBoxX() + previewBoxW() - 2
        FishSettings.customScoreboardAnchor = "Custom"
        FishSettings.customScoreboardHudX = if (right >= sw - 5) -1 else right
    }

    fun registerPreview() {
        fishmod.features.HudPreview.register("Custom Scoreboard") {
            val mc = Minecraft.getInstance()
            val b = preview()
            val gs = mc.window.guiScale.toInt().coerceAtLeast(1)
            fishmod.features.HudExample(b.width + 4, b.totalH) { drawBoard(it, mc.font, b, 2, 0, gs) }
        }
    }

    private fun renderInner(ctx: GuiGraphicsExtractor, screenW: Int) {
        if (fishmod.features.FishHudEditor.isOpen()) return
        val mc = Minecraft.getInstance()
        if (mc.level == null) return
        val sbTitle = SidebarCache.title ?: return
        val tr = mc.font

        val now = System.currentTimeMillis()
        if (now - builtAt >= CACHE_TTL_MS || builtVersion != SidebarCache.version) {
            builtAt = now
            builtVersion = SidebarCache.version
            val b0 = build(mc, sbTitle, readScoreboard())
            cur = Built(b0.title, b0.lines, b0.footer, stableWidth(measure(tr, b0), now))
        }
        val b = cur
        val width = b.width
        if (b.lines.isEmpty() && b.footer == null) return

        val totalH = b.totalH
        val screenH = mc.window.guiScaledHeight
        val anchor = FishSettings.customScoreboardAnchor
        val x2 = when {
            anchor.endsWith("Left") -> width + 3
            anchor.endsWith("Right") -> screenW - 3
            FishSettings.customScoreboardHudX < 0 -> screenW - 3
            else -> min(FishSettings.customScoreboardHudX, screenW - 3)
        }
        val x1 = x2 - width
        val y0 = when {
            anchor.startsWith("Top") -> 3
            anchor.startsWith("Middle") -> (screenH - totalH) / 2
            anchor.startsWith("Bottom") -> screenH - totalH - 3
            else -> FishSettings.customScoreboardHudY
        }

        val gs = mc.window.guiScale.toInt().coerceAtLeast(1)
        drawBoard(ctx, tr, b, x1, y0, gs)
    }

    private fun readScoreboard(): List<Raw> {
        return SidebarCache.entries
            .filter { !it.hidden }
            .sortedWith(compareByDescending<SidebarCache.Entry> { it.score }.thenBy { it.owner })
            .take(20)
            .map { e ->
                val team = e.team
                val c = if (team != null) Component.empty().append(team.playerPrefix).append(team.playerSuffix) else (e.display ?: Component.literal(e.owner))
                Raw(trimEnd(c), clean(c.string))
            }
    }

    private fun trimEnd(c: Component): Component {
        val segs = ArrayList<Pair<Style, String>>()
        c.visit(FormattedText.StyledContentConsumer<Unit> { st, t -> segs.add(st to t); Optional.empty() }, Style.EMPTY)
        while (segs.isNotEmpty()) {
            val (st, t) = segs.last()
            val tt = t.trimEnd { it.isWhitespace() || Character.getType(it).toByte() == Character.FORMAT }
            if (tt.isEmpty()) segs.removeAt(segs.size - 1) else { segs[segs.size - 1] = st to tt; break }
        }
        val out = Component.empty()
        for ((st, t) in segs) out.append(Component.literal(t).setStyle(st))
        return out
    }

    private fun build(mc: Minecraft, sbTitle: Component, raw: List<Raw>, ex: Boolean = false): Built {
        val used = BooleanArray(raw.size)
        fun take(pred: (Raw) -> Boolean): Raw? {
            val i = raw.indices.firstOrNull { !used[it] && pred(raw[it]) } ?: return null
            used[i] = true
            return raw[i]
        }
        for (i in raw.indices) if (raw[i].s.isEmpty()) used[i] = true

        val groups = HashMap<String, MutableList<Component>>()
        fun put(k: String, c: Component) { groups.getOrPut(k) { ArrayList() }.add(c) }

        val hyFooter = raw.indices.lastOrNull { !used[it] && raw[it].s.contains("hypixel", true) }?.let { used[it] = true; raw[it].c }
        val footer: Component? = if (!FishSettings.sbSectionFooter) null
            else FishSettings.sbFooterText.takeIf { it.isNotBlank() }?.let { Component.literal(it.replace('&', '§')) } ?: hyFooter

        take { HEADER.containsMatchIn(it.s) }?.let { h ->
            val m = HEADER.find(h.s)!!
            if (FishSettings.sbSectionHeader) {
                val irl = if (FishSettings.sbHeaderIrlTime) " " + LocalTime.now().format(IRL) else ""
                put("Header", Component.literal("§7${m.groupValues[1]}$irl"))
            }
            if (FishSettings.sbSectionServer && m.groupValues[2].isNotBlank()) put("Server", Component.literal("§8${m.groupValues[2]}"))
        }

        take { ScoreboardSection.DATE.matches(core(it.s)) }?.let { if (FishSettings.sbSectionDate) put("Date", Component.literal("§f" + bare(it.s))) }
        val timeIdx = raw.indices.firstOrNull { !used[it] && ScoreboardSection.TIME.matches(core(raw[it].s)) }
        if (timeIdx != null) {
            used[timeIdx] = true
            if (FishSettings.sbSectionTime) put("Time", Component.literal("§7" + bare(raw[timeIdx].s)))
        }
        val locIdx = raw.indices.firstOrNull { !used[it] && (LOCATION.containsMatchIn(raw[it].c.string) || ScoreboardSection.classify(raw[it].s) == ScoreboardSection.LOCATION) }
            ?: timeIdx?.plus(1)?.takeIf { it < raw.size && !used[it] && ':' !in raw[it].s && raw[it].s.isNotBlank() }
        if (locIdx != null) {
            used[locIdx] = true
            take { core(it.s) == "Rift Dimension" }?.let { if (FishSettings.sbSectionLocation) put("Location", it.c) }
            if (FishSettings.sbSectionLocation) put("Location", raw[locIdx].c)
            val guestIdx = locIdx + 1
            if (guestIdx < raw.size && !used[guestIdx] && (GUESTS.containsMatchIn(raw[guestIdx].s) || raw[guestIdx].s.startsWith("Nearby Players"))) {
                used[guestIdx] = true
                if (FishSettings.sbSectionLocation) put("Location", raw[guestIdx].c)
            }
            // Garden: "Plot - N" (and the pest count under it) sits right under the location row instead of at the bottom
            if (FishSettings.sbSectionLocation) {
                val plotIdx = raw.indices.firstOrNull { !used[it] && PLOT.containsMatchIn(core(raw[it].s)) }
                if (plotIdx != null) {
                    used[plotIdx] = true
                    put("Location", raw[plotIdx].c)
                    val pestIdx = plotIdx + 1
                    if (pestIdx < raw.size && !used[pestIdx] && PEST_COUNT.containsMatchIn(raw[pestIdx].s.trim())) {
                        used[pestIdx] = true
                        put("Location", raw[pestIdx].c)
                    }
                }
            }
        }

        if (FishSettings.sbSectionLevel) (if (ex) exLevel() else stickyLevel(mc))?.let { put("Level", it) }
        val purse = take { PURSE.containsMatchIn(it.s) }?.s?.also { if (!ex) lastPurse = it } ?: if (ex) null else lastPurse
        if (purse != null && FishSettings.sbSectionPurse) put("Purse", kv(purse, "§6"))
        val bank = take { ScoreboardSection.classify(it.s) == ScoreboardSection.BANK }?.let { bare(it.s) }
            ?: (if (ex) null else tabValue(TAB_BANK))?.let { "Bank: $it" }
        if (bank != null && FishSettings.sbSectionPurse) put("Bank", kv(bank, "§6"))
        val bits = take { BITS.containsMatchIn(it.s) }
        val motes = take { MOTES.containsMatchIn(it.s) }
        val showBits = bits != null && FishSettings.sbSectionBits
        val showMotes = motes != null && FishSettings.sbSectionMotes
        if (showBits && showMotes) {
            put("Bits", Component.literal("§fBits/Motes: §b${BITS.find(bits!!.s)!!.groupValues[1]}§7/§5${MOTES.find(motes!!.s)!!.groupValues[1]}"))
        } else if (showBits) put("Bits", kv(bits!!.s, "§b"))
        else if (showMotes) put("Bits", kv(motes!!.s, "§5"))
        val gems = take { ScoreboardSection.GEMS.matches(bare(it.s)) }?.let { bare(it.s) } ?: (if (ex) null else tabValue(TAB_GEMS))?.let { "Gems: $it" }
        if (gems != null && FishSettings.sbSectionGems) put("Gems", kv(gems, "§a"))
        val others = ArrayList<Pair<ScoreboardSection, Raw>>()
        while (true) {
            val r = take { ScoreboardSection.classify(it.s) in OTHER_CURRENCIES } ?: break
            others.add(ScoreboardSection.classify(r.s) to r)
        }
        if (others.none { it.first == ScoreboardSection.SOULFLOW })
            (if (ex) "12,345" else tabValue(TAB_SOULFLOW))?.let { others.add(ScoreboardSection.SOULFLOW to Raw(kv("Soulflow: $it", "§3"), "Soulflow: $it")) }
        if (FishSettings.sbSectionOther) others.sortedBy { it.first.ordinal }.forEach { put("Currencies", it.second.c) }
        statLines(ex, ::put)
        while (true) {
            val ei = raw.indices.firstOrNull { !used[it] && EVENT.containsMatchIn(core(raw[it].s)) } ?: break
            used[ei] = true
            if (FishSettings.sbSectionOther) put("Events", raw[ei].c)
            if (core(raw[ei].s).startsWith("Jacob's Contest", true)) {
                var j = ei + 1
                while (j < raw.size && j <= ei + 3 && !used[j] && raw[j].s.isNotEmpty() && !EVENT.containsMatchIn(core(raw[j].s))) {
                    used[j] = true
                    if (FishSettings.sbSectionOther) put("Events", raw[j].c)
                    j++
                }
            }
        }

        val slayerIdx = raw.indices.firstOrNull { !used[it] && raw[it].s.equals("Slayer Quest", true) }
        if (slayerIdx != null) {
            var i = slayerIdx
            while (i < raw.size && i <= slayerIdx + 2 && raw[i].s.isNotEmpty()) {
                used[i] = true
                if (FishSettings.sbSectionSlayer) put("Slayer", if (i == slayerIdx) Component.literal("§fSlayer Quest") else raw[i].c)
                i++
            }
        }

        var last: ScoreboardSection? = null
        sidePowder.clear()
        for (i in raw.indices) {
            if (used[i]) continue
            val r = raw[i]
            val pm = POWDER.find(bare(r.s))
            if (pm != null && FishSettings.sbSectionPowder) { sidePowder[pm.groupValues[1]] = pm.groupValues[2]; continue }
            val sec = if (r.s.startsWith("- ") && last != null) last else ScoreboardSection.classify(r.s)
            last = sec
            if (sec == ScoreboardSection.POWDER || sec == ScoreboardSection.PARTY) continue
            if (FishSettings.sbSectionOther) put("Area", r.c)
        }

        if (FishSettings.sbSectionPowder && (ex || SkyblockLocation.getCurrentLocation() in MINING)) groups["Powder"] = (if (ex) exPowder() else powderLines()).toMutableList()
        groups["Mayor"] = (if (ex) exMayor(false) else mayorLines(false)).toMutableList()
        groups["Minister"] = (if (ex) exMayor(true) else mayorLines(true)).toMutableList()
        if (FishSettings.sbSectionParty) groups["Party"] = (if (ex) exParty() else partyLines()).toMutableList()

        val out = ArrayList<Component>()
        var gap = false
        for (k in layout()) {
            if (k == GAP) { gap = true; continue }
            val g = groups[k] ?: continue
            if (g.isEmpty()) continue
            if (gap && out.isNotEmpty()) out.add(BLANK)
            gap = false
            out.addAll(g)
        }
        return Built(sbTitle, out, footer, 0)
    }

    private val TAB_GEMS = Regex("""^Gems:\s*([\d,.]+[kKmMbB]?)""")
    private val TAB_BANK = Regex("""^(?:Co-op |Personal )?Bank:\s*(.+)$""")
    private val TAB_SOULFLOW =Regex("""^Soulflow:\s*([\d,.]+[kKmMbB]?)""")

    private fun tabValue(re: Regex): String? {
        for (e in TabListCache.entries) re.find(clean(e.stripped))?.let { return it.groupValues[1] }
        return null
    }

    private fun clean(s: String): String = TextStrip.plain(s).filter {
        !Character.isSurrogate(it) && Character.getType(it).toByte() != Character.FORMAT && Character.getType(it).toByte() != Character.PRIVATE_USE
    }.trim()

    private fun kv(s: String, col: String): Component {
        val i = s.indexOf(':')
        if (i < 0) return Component.literal("§f$s")
        return Component.literal("§f${s.substring(0, i)}: $col${s.substring(i + 1).trim()}")
    }

    private val LEADING_GLYPHS = Regex("""^[^\p{L}\p{N}]+""")
    private fun bare(s: String): String = s.replace(LEADING_GLYPHS, "").trim()
    private val TRAILING_GLYPHS = Regex("""[^\p{L}\p{N}]+$""")
    private fun core(s: String): String = bare(s).replace(TRAILING_GLYPHS, "").trim()

    private var lastLevel: Component? = null
    private var lastLevelAt = 0L

    private fun stickyLevel(mc: Minecraft): Component? {
        val now = System.currentTimeMillis()
        levelLine(mc)?.let { lastLevel = it; lastLevelAt = now; return it }
        return lastLevel?.takeIf { now - lastLevelAt < 5000L }
    }

    private var levelReName: String? = null
    private var levelRe: Regex? = null

    private fun levelLine(mc: Minecraft): Component? {
        val name = mc.player?.gameProfile?.name ?: return null
        if (name != levelReName) { levelReName = name; levelRe = Regex("""^\[(\d{1,4})\S*]\s+${Regex.escape(name)}\b""") }
        val re = levelRe ?: return null
        for (e in TabListCache.entries) {
            val m = re.find(e.stripped.trim()) ?: continue
            val lvl = m.groupValues[1]
            val style = if (FishSettings.prestigeColorsEnabled)
                Style.EMPTY.withColor(TextColor.fromRgb(fishmod.cosmetic.prestige.PrestigeLevelColors.rgb(lvl.toInt())))
                else styleOf(e.info.tabListDisplayName, lvl)
            return Component.literal("Level: ").withStyle(ChatFormatting.WHITE).append(Component.literal(lvl).withStyle(style))
        }
        return null
    }

    private fun styleOf(c: Component?, text: String): Style {
        var found: Style = Style.EMPTY.withColor(ChatFormatting.WHITE)
        c?.visit(FormattedText.StyledContentConsumer<Unit> { st, s ->
            if (s.contains(text)) { found = st; Optional.of(Unit) } else Optional.empty()
        }, Style.EMPTY)
        return found
    }

    private val sidePowder = HashMap<String, String>()
    private var lastPurse: String? = null
    private val powderLast = HashMap<String, Long>()
    private val powderGain = HashMap<String, Long>()
    private val powderGainAt = HashMap<String, Long>()

    private fun powderLines(): List<Component> {
        val found = HashMap<String, String>()
        for (e in TabListCache.entries) {
            val m = POWDER.find(e.stripped) ?: continue
            found.putIfAbsent(m.groupValues[1], m.groupValues[2])
        }
        val out = ArrayList<Component>()
        val now = System.currentTimeMillis()
        for ((k, col) in listOf("Mithril" to "§a", "Gemstone" to "§d", "Glacite" to "§b")) {
            val v = sidePowder[k] ?: found[k] ?: powderLast[k]?.let { "%,d".format(it) } ?: continue
            val n = v.replace(",", "").toLongOrNull()
            val prev = powderLast[k]
            if (n != null) {
                if (prev != null && n > prev) { powderGain[k] = n - prev; powderGainAt[k] = now }
                powderLast[k] = n
            }
            val gain = powderGain[k]?.takeIf { now - (powderGainAt[k] ?: 0L) < 5000L }
            out.add(Component.literal(" §7- §f$k: $col$v" + (gain?.let { " $col(+%,d)".format(it) } ?: "")))
        }
        if (out.isNotEmpty()) out.add(0, POWDER_TITLE)
        return out
    }

    private val POWDER_TITLE: Component = Component.literal("§fPowder")
    private val POWDER_STOPS = intArrayOf(0x55FF55, 0xFF55FF, 0x55FFFF)

    private fun powderTitle(): Component {
        val stops = POWDER_STOPS
        val word = "Powder"
        val out = Component.empty()
        val phase = (System.currentTimeMillis() % 3000L) / 3000f * stops.size
        for ((i, ch) in word.withIndex()) {
            val t = (phase + i * 0.25f) % stops.size
            val k = t.toInt() % stops.size
            val f = t - t.toInt()
            val a = stops[k]; val b = stops[(k + 1) % stops.size]
            fun mix(s: Int) = (((a shr s) and 255) * (1 - f) + ((b shr s) and 255) * f).roundToInt() shl s
            out.append(Component.literal(ch.toString()).withStyle(Style.EMPTY.withColor(TextColor.fromRgb(mix(16) or mix(8) or mix(0)))))
        }
        return out
    }

    const val GAP = "Gap"
    val ITEMS = listOf("Header", "Server", "Date", "Time", "Location", "Level", "Purse", "Bank", "Bits", "Gems", "Currencies", "Events",
        "Pet", "Arrows", "Accessory Power", "Slayer", "Area", "Powder", "Mayor", "Minister", "Party")
    const val DEFAULT_LAYOUT = "Header,Server,Gap,Date,Time,Location,Area,Gap,Level,Purse,Bank,Bits,Gems,Currencies,Gap,Events,Gap,Pet,Arrows,Accessory Power,Gap,Slayer,Gap,Powder,Gap,Mayor,Minister,Gap,Party"

    private fun on(k: String): Boolean = with(FishSettings) { when (k) {
        "Header" -> sbSectionHeader; "Server" -> sbSectionServer; "Date" -> sbSectionDate; "Time" -> sbSectionTime
        "Location" -> sbSectionLocation; "Level" -> sbSectionLevel; "Purse", "Bank" -> sbSectionPurse
        "Bits" -> sbSectionBits || sbSectionMotes; "Gems" -> sbSectionGems; "Currencies", "Area", "Events" -> sbSectionOther
        "Pet" -> sbSectionPet; "Arrows" -> sbSectionArrows; "Accessory Power" -> sbSectionMp; "Slayer" -> sbSectionSlayer
        "Powder" -> sbSectionPowder; "Mayor" -> sbSectionMayor; "Minister" -> sbSectionMinister; "Party" -> sbSectionParty
        else -> true
    } }

    fun shownLayout(): List<String> = layout().filter { on(it) }

    fun setShownLayout(v: List<String>) {
        val it = v.iterator()
        val full = layout().map { k -> if (on(k)) null else k }
        val out = full.map { k -> k ?: if (it.hasNext()) it.next() else null }.filterNotNull().toMutableList()
        while (it.hasNext()) out.add(it.next())
        FishSettings.sbLayout = out.joinToString(",")
    }

    fun layout(): List<String> {
        val out = ArrayList<String>()
        for (t in FishSettings.sbLayout.split(",")) {
            val k = t.trim()
            if (k.equals(GAP, true)) out.add(GAP)
            else ITEMS.firstOrNull { it.equals(k, true) }?.takeIf { it !in out }?.let { out.add(it) }
        }
        if ("Events" !in out) out.indexOf("Currencies").takeIf { it >= 0 }?.let { out.addAll(it + 1, listOf(GAP, "Events")) }
        out.addAll(ITEMS.filter { it !in out })
        return out
    }

    private fun mayorLines(minister: Boolean): List<Component> {
        val out = ArrayList<Component>()
        val name = MayorApi.mayorName()
        if (!minister && FishSettings.sbSectionMayor && name != null) {
            val left = MayorApi.termMsLeft() / 60_000
            val time = if (left >= 1440) "${left / 1440}d ${left % 1440 / 60}h" else "${left / 60}h ${left % 60}m"
            out.add(Component.literal("§6$name §7($time)"))
            for (p in MayorApi.mayorPerks()) out.add(Component.literal(" §8- §e$p"))
        }
        val min = MayorApi.ministerName()
        if (minister && FishSettings.sbSectionMinister && min != null) {
            out.add(Component.literal("§2$min"))
            MayorApi.ministerPerk()?.let { out.add(Component.literal(" §8- §e$it")) }
        }
        return out
    }

    @Volatile private var mp = -1
    private var mpAt = 0L

    private fun apiMp(): String? {
        val now = System.currentTimeMillis()
        val name = Minecraft.getInstance().player?.gameProfile?.name
        if (name != null && now - mpAt > 600_000L) {
            mpAt = now
            fishmod.utils.HypixelApi.getByNameSilent(name) { d -> if (d.magicalPower >= 0) mp = d.magicalPower }
        }
        return if (mp >= 0) "%,d".format(mp) else null
    }

    private fun statLines(ex: Boolean, put: (String, Component) -> Unit) {
        if (FishSettings.sbSectionPet) {
            val pet = if (ex) "Golden Dragon" else fishmod.features.hud.PetHud.activePetName()?.replace(PET_LEVEL_PREFIX, "")
            if (pet != null) {
                val lvl = if (ex) 200 else fishmod.features.hud.PetHud.activePetLevel()
                val rgb = if (ex) fishmod.features.hud.RarityTier.LEGENDARY.color else fishmod.features.hud.PetHud.activePetRarity().color
                val name = Component.literal(pet).withStyle(if (rgb == 0) Style.EMPTY.withColor(ChatFormatting.WHITE) else Style.EMPTY.withColor(TextColor.fromRgb(rgb and 0xFFFFFF)))
                put("Pet", Component.literal("Pet: " + (if (lvl > 0) "§7[Lvl $lvl] " else "")).withStyle(ChatFormatting.WHITE).append(name))
            }
        }
        if (FishSettings.sbSectionArrows) {
            val n = if (ex) 1234L else fishmod.features.extras.ArrowHud.count
            val type = if (ex) "Flint Arrow" else fishmod.features.extras.ArrowHud.type
            val label = if (type == "Unknown") "Arrows" else if (type.endsWith("s")) type else type + "s"
            val rgb = if (ex) 0xFFFFFF else fishmod.features.extras.ArrowHud.rarityRgb
            val chest = Minecraft.getInstance().player?.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.CHEST)
            val inf = !ex && chest != null && fishmod.features.visuals.ClassicSkyblock.skyblockId(chest) == "SKELETON_MASTER_CHESTPLATE"
            val v = if (inf) "§a∞" else (if (n <= 63) "§c" else if (n < 127) "§6" else "§a") + "%,d".format(n)
            if (n >= 0 || inf) put("Arrows", Component.literal(label).withStyle(Style.EMPTY.withColor(TextColor.fromRgb(if (rgb != 0) rgb else 0xFFFFFF))).append(Component.literal("§f: $v")))
        }
        if (FishSettings.sbSectionMp) (if (ex) "1,234" else apiMp())?.let { put("Accessory Power", Component.literal("§fAccessory Power: §6$it")) }
    }

    private fun partyLines(): List<Component> {
        val tab = TabListCache.entries
        val i = tab.indexOfFirst { PARTY.containsMatchIn(it.stripped.trim()) }
        if (i < 0) return emptyList()
        val out = arrayListOf<Component>(Component.literal("§9Party §7(${PARTY.find(tab[i].stripped.trim())!!.groupValues[1]})"))
        var j = i + 1
        while (j < tab.size && out.size < 6) {
            val s = tab[j].stripped.trim()
            if (s.isEmpty() || s.endsWith(":")) break
            out.add(Component.literal(" §7- ").append(tab[j].info.tabListDisplayName ?: Component.literal(s)))
            j++
        }
        return out
    }
}
