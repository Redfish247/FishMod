package fishmod.features.diana
import fishmod.compat.curScreen
import fishmod.utils.TextStrip
import fishmod.compat.hudHidden

import fishmod.features.FishHudEditor
import fishmod.features.HudExample
import fishmod.features.HudPreview
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.inventory.InventoryScreen
import net.minecraft.resources.Identifier

object DianaTrackerHud {

    private val LOOT_ORDER = listOf(
        "SHIMMERING_WOOL" to "§cShimmering Wool", "MANTI_CORE" to "§cManti-core", "KING_MINOS_SHARD" to "§cKing Minos Shard",
        "FATEFUL_STINGER" to "§dFateful Stinger", "CHIMERA" to "§dChimera", "BRAIN_FOOD" to "§5Brain Food", "LOOTING_7" to "§5Looting 7",
        "MINOS_RELIC" to "§5Minos Relic", "SPHINX_SHARD" to "§5Sphinx Shard", "BRAIDED_GRIFFIN_FEATHER" to "§5Braided Griffin Feather",
        "DAEDALUS_STICK" to "§6Daedalus Stick", "MINOTAUR_SHARD" to "§6Minotaur Shard", "GRIFFIN_FEATHER" to "§6Griffin Feather",
        "MYTHOS_FRAGMENT" to "§6Mythos Fragment", "WASHED_UP_SOUVENIR" to "§6Washed-up Souvenir", "CRETAN_URN" to "§2Cretan Urn",
        "DWARF_TURTLE_SHELMET" to "§2Dwarf Turtle Shelmet", "CROCHET_TIGER_PLUSHIE" to "§2Crochet Tiger Plushie",
        "ANTIQUE_REMEDIES" to "§2Antique Remedies", "CRETAN_BULL_SHARD" to "§2Cretan Bull Shard", "HARPY_SHARD" to "§2Harpy Shard",
        "HILT_OF_REVELATIONS" to "§9Hilt of Revelations", "MINOS_HUNTER_SHARD" to "§9Minos Hunter Shard",
        "CROWN_OF_GREED" to "§6Crown of Greed", "MYTHOLOGICAL_DYE" to "§5Mythological Dye", "ENCHANTED_GOLD" to "§9Enchanted Gold",
        "ENCHANTED_ANCIENT_CLAW" to "§9Enchanted Ancient Claw", "ANCIENT_CLAW" to "§9Ancient Claw",
    )
    private val MOB_COLOR = mapOf(
        "KING_MINOS" to "§c", "MANTICORE" to "§c", "MINOS_INQUISITOR" to "§d", "SPHINX" to "§5",
        "MINOS_CHAMPION" to "§6", "MINOTAUR" to "§6", "MINOS_HUNTER" to "§9",
    )
    private class Stat(val key: String, val color: String, val label: String, val ls: Boolean = false)
    private val STATS = listOf(
        Stat("MOBS_KING_MINOS", "§c", "Mobs since King"),
        Stat("SHIMMERING_WOOL", "§c", "Kings since Wool", true),
        Stat("MOBS_MANTICORE", "§c", "Mobs since Manti"),
        Stat("MANTI_CORE", "§c", "Mantis since Core", true),
        Stat("FATEFUL_STINGER", "§c", "Mantis since Stinger", true),
        Stat("MOBS_MINOS_INQUISITOR", "§d", "Mobs since Inq"),
        Stat("CHIMERA", "§d", "Inqs since Chimera", true),
        Stat("MOBS_SPHINX", "§d", "Mobs since Sphinx"),
        Stat("BRAIN_FOOD", "§5", "Sphinxes since Food", true),
        Stat("MINOS_RELIC", "§5", "Champs since Relic"),
        Stat("DAEDALUS_STICK", "§6", "Minotaurs since Stick"),
    )

    private class Row(val id: String?, val text: String, val tail: String? = null, val tailX: Int = 0) {
        fun width(font: net.minecraft.client.gui.Font): Int =
            if (tail == null) font.width(text) else tailX + font.width(tail)
    }
    private class Hud(val gx: () -> Int, val gy: () -> Int, val gs: () -> Double, val on: () -> Boolean, val make: () -> List<Row>)

    private class Src(
        val tracker: (String) -> DianaTracker.Tracker?, val price: (String) -> Double, val paused: Boolean,
        val since: (String) -> Int, val mf: (String) -> Int, val example: Boolean = false,
    ) {
        fun mode(setting: String) = if (example && setting == "Off") "Event" else setting
        fun profit(t: DianaTracker.Tracker) = t.items.entries.sumOf { (k, n) -> if (k == "COINS") n.toDouble() else price(k) * n }
    }
    private fun live() = Src(DianaTracker::tracker, DianaTracker::priceOf, DianaTracker.paused(), DianaTracker::sinceCount, DianaTracker::highestMf)

    private fun exampleTracker(): DianaTracker.Tracker = DianaTracker.Tracker().also { t ->
        t.year = DianaTracker.tracker("Event")?.year ?: 0
        t.timeMs = 18_000_000L
        for ((k, n) in listOf("SHIMMERING_WOOL" to 1L, "CHIMERA" to 2L, "CHIMERA_LS" to 1L, "MANTI_CORE" to 1L, "DAEDALUS_STICK" to 3L,
            "GRIFFIN_FEATHER" to 214L, "MINOS_RELIC" to 4L, "ENCHANTED_GOLD" to 36L, "COINS" to 48_500_000L, "TOTAL_BURROWS" to 1840L, "SHURIKENS_USED" to 120L)) t.items[k] = n
        for ((k, n) in listOf("TOTAL_MOBS" to 412L, "KING_MINOS" to 3L, "MANTICORE" to 8L, "MINOS_INQUISITOR" to 24L, "SPHINX" to 21L,
            "MINOS_CHAMPION" to 58L, "MINOTAUR" to 96L, "HARPY" to 40L, "CRETAN_BULL" to 35L, "MINOS_INQUISITOR_LS" to 2L)) t.mobs[k] = n
    }
    private val EX_PRICES = mapOf("SHIMMERING_WOOL" to 25_000_000.0, "CHIMERA" to 190_000_000.0, "MANTI_CORE" to 12_000_000.0,
        "DAEDALUS_STICK" to 1_500_000.0, "GRIFFIN_FEATHER" to 70_000.0, "MINOS_RELIC" to 950_000.0, "ENCHANTED_GOLD" to 60_000.0)
    private fun example() = Src({ exampleTracker() }, { EX_PRICES[it.removeSuffix("_LS")] ?: 0.0 }, false,
        { 5 + Math.abs(it.hashCode()) % 90 }, { 30 + Math.abs(it.hashCode()) % 200 }, true)

    private fun registerExample(name: String, lines: (Src) -> List<Row>) {
        HudPreview.register(name) {
            val rows = lines(example()).filter { !isHiddenRow(it) }
            val font = Minecraft.getInstance().font
            val w = rows.maxOfOrNull { it.width(font) } ?: 0
            HudExample(w, HudPreview.textHeight(rows.size, 10)) { ctx -> drawRows(ctx, rows, false, false) }
        }
    }
    private class Cache(var version: Int = -1, var at: Long = 0L, var rows: List<Row> = emptyList())
    private val caches = HashMap<String, Cache>()
    private val huds = LinkedHashMap<String, Hud>()

    fun init() {
        reg("Diana Loot Tracker", "diana_loot", 200, 250,
            { DianaSettings.dianaLootPosX }, { DianaSettings.dianaLootPosX = it },
            { DianaSettings.dianaLootPosY }, { DianaSettings.dianaLootPosY = it },
            { DianaSettings.dianaLootPosScale }, { DianaSettings.dianaLootPosScale = it },
            { DianaSettings.dianaLootTracker != "Off" }, ::lootRows)
        registerExample("Diana Loot Tracker", ::lootRows)
        reg("Diana Mob Tracker", "diana_mobs", 160, 150,
            { DianaSettings.dianaMobPosX }, { DianaSettings.dianaMobPosX = it },
            { DianaSettings.dianaMobPosY }, { DianaSettings.dianaMobPosY = it },
            { DianaSettings.dianaMobPosScale }, { DianaSettings.dianaMobPosScale = it },
            { DianaSettings.dianaMobTracker != "Off" }, ::mobRows)
        registerExample("Diana Mob Tracker", ::mobRows)
        reg("Diana Stats", "diana_stats", 140, 135,
            { DianaSettings.dianaStatsPosX }, { DianaSettings.dianaStatsPosX = it },
            { DianaSettings.dianaStatsPosY }, { DianaSettings.dianaStatsPosY = it },
            { DianaSettings.dianaStatsPosScale }, { DianaSettings.dianaStatsPosScale = it },
            { DianaSettings.dianaStatsTracker }, ::statRows)
        registerExample("Diana Stats", ::statRows)
        reg("Diana Magic Find", "diana_mf", 130, 80,
            { DianaSettings.dianaMfPosX }, { DianaSettings.dianaMfPosX = it },
            { DianaSettings.dianaMfPosY }, { DianaSettings.dianaMfPosY = it },
            { DianaSettings.dianaMfPosScale }, { DianaSettings.dianaMfPosScale = it },
            { DianaSettings.dianaMfTracker }, ::mfRows)
        registerExample("Diana Magic Find", ::mfRows)

        ScreenEvents.AFTER_INIT.register(ScreenEvents.AfterInit { _, screen, _, _ ->
            if (screen !is InventoryScreen) return@AfterInit
            ScreenEvents.afterExtract(screen).register(ScreenEvents.AfterExtract { _, ctx, mx, my, _ ->
                forVisible { id, h ->
                    val r = rows(id, h)
                    draw(ctx, r, h.gx(), h.gy(), h.gs(), true)
                    val mode = when (id) { "diana_loot" -> DianaSettings.dianaLootTracker; "diana_mobs" -> DianaSettings.dianaMobTracker; else -> "" }
                    if (r.isNotEmpty() && mode == "Session") fishmod.features.general.TrackerResetButton.draw(ctx, "diana:$id", h.gx(), h.gy() + (r.size * 10 * h.gs()).toInt() + 2, h.gs(), mx, my) { DianaTracker.resetSession() }
                }
            })
            ScreenMouseEvents.allowMouseClick(screen).register(ScreenMouseEvents.AllowMouseClick { _, click ->
                fishmod.compat.GLFW.btn(click) != 0 || !onClick(click.x(), click.y())
            })
        })
    }

    private fun shown() = DianaSettings.dianaTracker && Diana.active()

    private inline fun forVisible(f: (String, Hud) -> Unit) {
        if (!shown()) return
        for ((id, h) in huds) if (h.on()) f(id, h)
    }

    private fun onClick(mx: Double, my: Double): Boolean {
        val font = Minecraft.getInstance().font
        forVisible { id, h ->
            val sc = h.gs()
            val lx = (mx - h.gx()) / sc; val ly = (my - h.gy()) / sc
            if (lx < 0 || ly < 0) return@forVisible
            val row = rows(id, h).getOrNull((ly / 10).toInt()) ?: return@forVisible
            val w = row.width(font) + if (row.id?.startsWith("cycle:") == true) font.width(" [click to swap]") else 0
            if (row.id == null || lx > w) return@forVisible
            if (row.id.startsWith("cycle:")) cycleMode(row.id) else DianaTracker.toggleHidden(row.id)
            return true
        }
        return false
    }

    private val MODES = listOf("Event", "Session", "Total")

    private fun cycleMode(id: String) {
        fun next(m: String) = MODES[(MODES.indexOf(m) + 1) % MODES.size]
        if (id == "cycle:loot") DianaSettings.dianaLootTracker = next(DianaSettings.dianaLootTracker)
        else DianaSettings.dianaMobTracker = next(DianaSettings.dianaMobTracker)
        caches.clear()
        runCatching { fishmod.utils.config.FishConfig.manager.save() }
    }

    private fun reg(
        name: String, id: String, w: Int, h: Int,
        gx: () -> Int, sx: (Int) -> Unit, gy: () -> Int, sy: (Int) -> Unit,
        gs: () -> Double, ss: (Double) -> Unit, on: () -> Boolean, lines: (Src) -> List<Row>,
    ) {
        FishHudEditor.register(name, gx, sx, gy, sy, w, h, gs, ss, { DianaSettings.dianaTracker && on() })
        FishHudEditor.onlyWhen(name) { Diana.hudContext() }
        val hud = Hud(gx, gy, gs, on) { lines(live()) }
        huds[id] = hud
        fishmod.utils.rendering.FishHudLayer.addLast(Identifier.fromNamespaceAndPath("fishmod", id), name) { ctx, _ ->
            if (!FishHudEditor.isOpen() && Minecraft.getInstance().curScreen !is InventoryScreen && !Minecraft.getInstance().options.keyPlayerList.isDown && shown() && on())
                draw(ctx, rows(id, hud), gx(), gy(), gs(), false)
        }
    }

    private fun rows(id: String, h: Hud): List<Row> {
        val c = caches.getOrPut(id) { Cache() }
        val now = System.currentTimeMillis()
        if (c.version != DianaTracker.version || now - c.at > 1000) {
            c.version = DianaTracker.version; c.at = now; c.rows = h.make()
        }
        return c.rows
    }

    private fun draw(ctx: GuiGraphicsExtractor, rows: List<Row>, x: Int, y: Int, scale: Double, editing: Boolean) {
        val mc = Minecraft.getInstance()
        if (mc.player == null || mc.hudHidden || rows.isEmpty()) return
        val pose = ctx.pose()
        pose.pushMatrix()
        pose.translate(x.toFloat(), y.toFloat())
        pose.scale(scale.toFloat(), scale.toFloat())
        drawRows(ctx, rows, editing, true)
        pose.popMatrix()
    }

    private fun isHiddenRow(r: Row) = r.id != null && !r.id.startsWith("cycle:") && DianaTracker.isHidden(r.id)

    private fun drawRows(ctx: GuiGraphicsExtractor, rows: List<Row>, editing: Boolean, useHidden: Boolean) {
        val mc = Minecraft.getInstance()
        var i = 0
        for (r in rows) {
            val hidden = useHidden && isHiddenRow(r)
            if (hidden && !editing) continue
            val font = mc.font
            if (editing && r.id?.startsWith("cycle:") == true) {
                ctx.text(font, r.text + " §8[click to swap]", 0, i * 10, -1, true)
            } else if (r.tail == null) {
                ctx.text(font, if (hidden) "§7§m" + TextStrip.plain(r.text) else r.text, 0, i * 10, -1, true)
            } else {
                val strike = hidden
                val left = if (strike) "§7§m" + TextStrip.plain(r.text) else r.text
                val right = if (strike) "§7§m" + TextStrip.plain(r.tail) else r.tail
                ctx.text(font, left, r.tailX - 6 - font.width(left), i * 10, -1, true)
                ctx.text(font, right, r.tailX, i * 10, -1, true)
            }
            i++
        }
    }

    private fun title(label: String, mode: String, t: DianaTracker.Tracker) =
        "§e§l$label §7(" + (if (mode == "Event" && t.year > 0) "Year ${DianaTracker.termLabel(t.year)}" else mode) + ")"

    private fun lootRows(src: Src): List<Row> {
        val mode = src.mode(DianaSettings.dianaLootTracker)
        val t = src.tracker(mode) ?: return emptyList()
        val hide = DianaSettings.dianaHideUnobtained
        val font = Minecraft.getInstance().font
        val out = ArrayList<Row>()
        out += Row("cycle:loot", title("Diana Loot", mode, t))

        data class ItemLine(val id: String, val value: String, val tail: String)
        val items = ArrayList<ItemLine>()
        for ((k, label) in LOOT_ORDER) {
            val n = t.item(k); val ls = t.item(k + "_LS")
            if (hide && n + ls == 0L) continue
            val coins = src.price(k) * (n + ls)
            val value = if (coins > 0) "§6${DianaTracker.short(coins)}" else ""
            val lsText = if (ls > 0) "§f+$ls LS" + pct(t, k, ls, "_LS") else ""
            if (DianaSettings.dianaLsOwnLine) {
                val p = src.price(k)
                items += ItemLine("loot:$k", if (p * n > 0) "§6${DianaTracker.short(p * n)}" else "", "§7| $label §f$n" + pct(t, k, n, ""))
                if (lsText.isNotEmpty()) items += ItemLine("loot:${k}_LS", if (p * ls > 0) "§6${DianaTracker.short(p * ls)}" else "", "§7| $label $lsText")
            } else {
                items += ItemLine("loot:$k", value, "§7| $label §f$n" + pct(t, k, n, "") + (if (lsText.isNotEmpty()) " $lsText" else ""))
            }
        }
        val valueColW = items.maxOfOrNull { font.width(it.value) } ?: 0
        val itemX = valueColW + 6
        for (line in items) out += Row(line.id, line.value, line.tail, itemX)

        val burrows = t.item("TOTAL_BURROWS").toDouble()
        val profit = src.profit(t)
        out += Row("loot:COINS", "§6Coins §6${DianaTracker.short(t.item("COINS").toDouble())}")
        out += Row("loot:BURROWS", "§7Burrows §f${"%,d".format(burrows.toLong())} §7(${"%.1f".format(DianaTracker.perHour(burrows, t))}/h)")
        t.item("SHURIKENS_USED").takeIf { it > 0 }?.let { out += Row("loot:SHURIKENS", "§7Shurikens Used §f${"%,d".format(it)}") }
        out += Row("loot:PLAYTIME", "§7Playtime §f${DianaTracker.fmtTime(t.timeMs)}" + if (src.paused) " §c[Paused]" else "")
        out += Row("loot:PROFIT", "§eProfit §6${DianaTracker.short(profit)} §7(${DianaTracker.short(DianaTracker.perHour(profit, t))}/h)")
        return out
    }

    private val PCT_DROPS = setOf("CHIMERA", "FATEFUL_STINGER", "SHIMMERING_WOOL", "MANTI_CORE", "MINOS_RELIC", "BRAIN_FOOD", "LOOTING_7")

    private fun pct(t: DianaTracker.Tracker, k: String, n: Long, suffix: String): String {
        if (k !in PCT_DROPS || n <= 0) return ""
        val src = DianaTracker.drop(k).source ?: return ""
        val kills = t.mob(src + suffix)
        if (kills <= 0) return ""
        val rate = n * 100.0 / kills
        return " §7(${"%.2f".format(rate)}%)" + oddsDiff(k, src, rate, suffix)
    }

    private val NEU_ID = mapOf("CHIMERA" to "ULTIMATE_CHIMERA;1", "LOOTING_7" to "LOOTING;7")

    private fun oddsDiff(k: String, mob: String, rate: Double, suffix: String): String {
        if (suffix.isNotEmpty()) return ""
        val mf = DianaTracker.lastMf(k).takeIf { it > 0 } ?: return ""
        val base = fishmod.features.extras.DropCalc.baseChance(NEU_ID[k] ?: k, mob) ?: return ""
        val diff = rate - fishmod.features.extras.DropCalc.withMf(base, mf.toDouble()) * 100
        return if (diff >= 0) " §a+${"%.2f".format(diff)}%" else " §c${"%.2f".format(diff)}%"
    }

    private fun mobRows(src: Src): List<Row> {
        val mode = src.mode(DianaSettings.dianaMobTracker)
        val t = src.tracker(mode) ?: return emptyList()
        val tot = t.mob("TOTAL_MOBS")
        val out = ArrayList<Row>()
        out += Row("cycle:mobs", title("Diana Mobs", mode, t))
        for (name in DianaTracker.MOBS) {
            val k = DianaTracker.key(name)
            val n = t.mob(k); val ls = t.mob(k + "_LS")
            if (DianaSettings.dianaHideUnobtained && n + ls == 0L) continue
            val pct = if (tot > 0) n * 100.0 / tot else 0.0
            out += Row("mob:$k", "${MOB_COLOR[k] ?: "§a"}$name §f$n §7(${"%.2f".format(pct)}%)" + (if (ls > 0) " §8+$ls LS" else ""))
        }
        out += Row("mob:TOTAL", "§7Total §f${"%,d".format(tot)} §8(${"%.0f".format(DianaTracker.perHour(tot.toDouble(), t))}/h)")
        return out
    }

    private fun statRows(src: Src): List<Row> =
        listOf(Row(null, "§e§lDiana Stats")) + STATS.map { s ->
            val ls = if (s.ls) "§7, ${s.color}since §7[§bLS§7]: §b${"%,d".format(src.since(s.key + "_LS"))}" else ""
            Row("stat:${s.key}", "§7 - ${s.color}${s.label}: §b${"%,d".format(src.since(s.key))}$ls")
        }

    private fun mfRows(src: Src): List<Row> {
        val out = arrayListOf(Row(null, "§e§lHighest Magic Find"))
        for (d in DianaTracker.DROPS) {
            if (d.source == null) continue
            val mf = src.mf(d.key)
            if (DianaSettings.dianaHideUnobtained && mf == 0) continue
            out += Row("mf:${d.key}", "${d.color}${d.name}§7: §b$mf% ✯")
        }
        return out
    }
}
