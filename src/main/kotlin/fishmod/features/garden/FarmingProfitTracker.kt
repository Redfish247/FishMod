package fishmod.features.garden

import fishmod.features.garden.visitors.Pests
import fishmod.features.garden.visitors.Visitors
import fishmod.compat.curScreen

import com.google.gson.GsonBuilder
import fishmod.features.FishHudEditor
import fishmod.features.ProfitTrackerKit
import fishmod.features.ProfitTrackerKit.Row
import fishmod.features.dungeon.trackers.CroesusPrices
import fishmod.features.mining.MiningHuds
import fishmod.utils.FishMsg
import fishmod.utils.TextStrip
import fishmod.utils.data.ItemTools
import fishmod.utils.events.FishEvents
import fishmod.utils.networth.ItemsDb
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.inventory.InventoryScreen
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.HoverEvent
import net.minecraft.resources.Identifier
import java.io.File
import fishmod.features.garden.GardenSettings as S

object FarmingProfitTracker {

    enum class Cat(val display: String, override val color: String, override val short: String) : ProfitTrackerKit.Cat {
        PESTS("Pests", "§c", "Pest"), CROPS("Crops", "§a", "Crop"), VISITORS("Visitors", "§b", "Visitor"), RARE("Rare Crops", "§6", "Rare");
        companion object { fun of(s: String) = entries.firstOrNull { it.display == s } }
    }

    val CATEGORIES = arrayOf("Combined") + Cat.entries.map { it.display }
    val SORTS = arrayOf("Most Profit", "Least Profit", "Category")

    class Tracker {
        var items: MutableMap<String, Long> = LinkedHashMap()
        var counts: MutableMap<String, Long> = LinkedHashMap()
        var timeMs = 0L
        var catStartMs: MutableMap<String, Long> = LinkedHashMap()
        var feverMs = 0L
    }
    private class Persisted { var session = Tracker(); var total = Tracker() }

    private const val FILE_PATH = "config/fishmod/farming_profit.json"
    private val GSON = GsonBuilder().setPrettyPrinting().create()
    private var data = Persisted()
    private var dirty = false
    private var lastSaveMs = 0L
    var version = 0; private set

    private val DROP = Regex("""received (\d+)x (.+?) for killing an? ([A-Za-z ]+)!""")
    private val ACCEPTED = Regex("""^OFFER ACCEPTED with (.+?) \((\w+)\)""")
    private val COPPER = Regex("""^\+([\d,]+) Copper""")
    private val GXP = Regex("""^\+([\d,]+) Garden Experience""")
    private val REWARD_ITEM = Regex("""^\+?\s*(?:([\d,]+)x?\s+)?(.+?)(?:\s+x([\d,]+))?$""")
    private val SACK_LINE = Regex("""([+-])([\d,]+) ([^(\n]+)""")
    private val RARE_CROP = Regex("^(?:VERY )?RARE CROP!")
    private val PAREN = Regex("""\(([^)]+)\)""")
    private val TRAIL_PAREN = Regex("""\s*\(.*\)\s*$""")

    private var rewardUntil = 0L
    private var lastActivityMs = 0L
    private var lastTickMs = 0L

    fun init() {
        load()
        ProfitTrackerKit.registerEdit("farmingtracker", "farming profit", Cat.CROPS, Cat.entries.toTypedArray(), { data.session.items.keys + data.total.items.keys }) { c, n, v -> add(c, n, v) }
        ClientTickEvents.END_CLIENT_TICK.register { tick() }
        ClientLifecycleEvents.CLIENT_STOPPING.register { save(true) }
        FishEvents.worldChange.register { save(true); pending.clear(); invSnap = null; rewardUntil = 0L; false }
        FishEvents.chat.register { text ->
            if (S.gardenProfit && Garden.inGarden()) runCatching { onChat(text) }
            false
        }

        for (v in VIEWS) {
            FishHudEditor.register(v.name, { v.x() }, { v.sx(it) }, { v.y() }, { v.sy(it) }, 180, 120, { v.sc() }, { v.ssc(it) }) { S.gardenProfit && v.on() }
            fishmod.features.HudPreview.register(v.name) { MiningHuds.exampleOf(exampleLines(v.cat())) }
            if (v !== VIEWS[0]) FishHudEditor.onlyWhen(v.name) { Garden.inGarden() }
            fishmod.utils.rendering.FishHudLayer.addLast(Identifier.fromNamespaceAndPath("fishmod", v.id), v.name) { ctx, _ ->
                if (!FishHudEditor.isOpen() && Minecraft.getInstance().curScreen !is InventoryScreen && v.shown())
                    MiningHuds.draw(ctx, v.lines(), v.x(), v.y(), v.sc())
            }
        }
        ScreenEvents.AFTER_INIT.register(ScreenEvents.AfterInit { _, screen, _, _ ->
            if (screen !is InventoryScreen) return@AfterInit
            ScreenEvents.afterExtract(screen).register(ScreenEvents.AfterExtract { _, ctx, mx, my, _ ->
                for (v in VIEWS) {
                    if (!v.shown()) continue
                    val l = v.lines()
                    MiningHuds.draw(ctx, l, v.x(), v.y(), v.sc())
                    if (S.gardenProfitMode != "Total")
                        fishmod.features.general.TrackerResetButton.draw(ctx, v.id, v.x(), v.y() + (l.size * 10 * v.sc()).toInt() + 2, v.sc(), mx, my) { resetCat(v.cat()) }
                }
            })
            ScreenMouseEvents.allowMouseScroll(screen).register(ScreenMouseEvents.AllowMouseScroll { _, mx, my, _, d ->
                val v = VIEWS.firstOrNull { it.shown() && it.over(mx, my) } ?: return@AllowMouseScroll true
                v.scroll = (v.scroll + if (d > 0) -1 else 1).coerceAtLeast(0); version++
                false
            })
        })
    }

    private fun shown() = S.gardenProfit && Garden.inGarden()

    private class View(val name: String, val id: String, val cat: () -> Cat?, val on: () -> Boolean,
                       val x: () -> Int, val sx: (Int) -> Unit, val y: () -> Int, val sy: (Int) -> Unit, val sc: () -> Double, val ssc: (Double) -> Unit) {
        var scroll = 0
        val cache = ProfitTrackerKit.LineCache()
        fun lines() = cache.get(version) { buildLines(tracker(), ::priceOf, this, S.gardenRareCropCount, cat()) }
        fun shown() = S.gardenProfit && on() && Garden.inGarden()
        fun over(mx: Double, my: Double): Boolean {
            val lx = (mx - x()) / sc(); val ly = (my - y()) / sc()
            return lx in 0.0..220.0 && ly >= 0 && ly <= (S.gardenProfitLines + 4) * 10
        }
    }

    private fun split(cat: Cat, on: () -> Boolean, x: () -> Int, sx: (Int) -> Unit, y: () -> Int, sy: (Int) -> Unit, sc: () -> Double, ssc: (Double) -> Unit) =
        View("Farming Profit: " + cat.display, "farming_profit_" + cat.name.lowercase(), { cat }, { S.gardenProfitSplit && on() }, x, sx, y, sy, sc, ssc)

    private val VIEWS = listOf(
        View("Farming Profit", "farming_profit", { Cat.of(S.gardenProfitCategory) }, { !S.gardenProfitSplit },
            { S.gardenProfitHudX }, { S.gardenProfitHudX = it }, { S.gardenProfitHudY }, { S.gardenProfitHudY = it }, { S.gardenProfitHudScale }, { S.gardenProfitHudScale = it }),
        split(Cat.CROPS, { S.fpCropsOn }, { S.fpCropsX }, { S.fpCropsX = it }, { S.fpCropsY }, { S.fpCropsY = it }, { S.fpCropsScale }, { S.fpCropsScale = it }),
        split(Cat.PESTS, { S.fpPestsOn }, { S.fpPestsX }, { S.fpPestsX = it }, { S.fpPestsY }, { S.fpPestsY = it }, { S.fpPestsScale }, { S.fpPestsScale = it }),
        split(Cat.VISITORS, { S.fpVisitorsOn }, { S.fpVisitorsX }, { S.fpVisitorsX = it }, { S.fpVisitorsY }, { S.fpVisitorsY = it }, { S.fpVisitorsScale }, { S.fpVisitorsScale = it }),
        split(Cat.RARE, { S.fpRareOn }, { S.fpRareX }, { S.fpRareX = it }, { S.fpRareY }, { S.fpRareY = it }, { S.fpRareScale }, { S.fpRareScale = it }))

    private val COUNT_KEYS = mapOf(Cat.PESTS to listOf("Pests Killed"), Cat.VISITORS to listOf("Visitors", "Copper", "Garden XP"), Cat.RARE to listOf("Rare Crops"))

    private fun resetCat(c: Cat?) {
        if (c == null) { resetSession(); return }
        data.session.items.keys.removeIf { it.startsWith(c.name + "|") }
        COUNT_KEYS[c]?.forEach { data.session.counts.remove(it) }
        data.session.catStartMs[c.name] = data.session.timeMs
        changed()
        FishMsg.send("§aFarming profit ${c.display} session reset.")
    }

    private fun onChat(text: Component) {
        val raw = Garden.strip(text.string)
        val s = raw.trim()
        val now = System.currentTimeMillis()
        if (s.startsWith("[Sacks]")) { onSacks(text, now); return }
        DROP.find(s)?.let { m ->
            count("Pests Killed")
            credit(Cat.PESTS, m.groupValues[2].trim(), m.groupValues[1].toLongOrNull() ?: 1L, now)
            return
        }
        if (RARE_CROP.containsMatchIn(s)) { onRareCrop(s, now); return }
        if (ACCEPTED.containsMatchIn(s)) { count("Visitors"); rewardUntil = now + 2000; return }
        if (now < rewardUntil && (s.startsWith("+") || raw.startsWith("    "))) onReward(s, now)
    }

    private fun onReward(s: String, now: Long) {
        COPPER.find(s)?.let { count("Copper", num(it.groupValues[1])); return }
        GXP.find(s)?.let { count("Garden XP", num(it.groupValues[1])); return }
        val m = REWARD_ITEM.find(s) ?: return
        val n = num(m.groupValues[1].ifEmpty { m.groupValues[3] }).takeIf { it > 0 } ?: 1L
        credit(Cat.VISITORS, m.groupValues[2].trim(), n, now)
    }

    // Unknown line format: count it, and credit whichever candidate name ItemsDb can price
    private fun onRareCrop(s: String, now: Long) {
        count("Rare Crops")
        val rest = s.replace(RARE_CROP, "").trim()
        val cands = listOf(rest, rest.replace(TRAIL_PAREN, ""), rest.substringBefore(" (")) + PAREN.findAll(rest).map { it.groupValues[1] }.toList()
        val name = cands.map { it.trim() }.firstOrNull { it.isNotEmpty() && idOf(it) != null } ?: return
        credit(Cat.RARE, name, 1L, now)
    }

    private fun credit(cat: Cat, name: String, n: Long, now: Long) {
        if (name.isEmpty() || n <= 0) return
        if (idOf(name) == null) { fishmod.utils.debug.FishDebug.LOGGER.debug("[FarmingProfit] unpriced {} drop skipped: '{}' x{}", cat, name, n); return }
        add(cat, name, n)
        // Entries for items the Sacks summary never repeats would pile up; drop the stale ones on every credit
        val q = pending.getOrPut(norm(name)) { ArrayList() }
        q.removeAll { now - it[1] > 90_000 }
        q += longArrayOf(n, now)
    }

    private fun num(s: String) = s.replace(",", "").toLongOrNull() ?: 0L

    private val pending = HashMap<String, MutableList<LongArray>>()
    private fun norm(name: String) = name.trimStart { !it.isLetterOrDigit() }.lowercase()

    private fun consumePending(item: String, n: Long, now: Long): Long {
        val q = pending[norm(item)] ?: return n
        q.removeAll { now - it[1] > 90_000 }
        var left = n
        val it = q.iterator()
        while (left > 0 && it.hasNext()) {
            val e = it.next()
            val take = minOf(left, e[0]); left -= take; e[0] -= take
            if (e[0] <= 0) it.remove()
        }
        return left
    }

    private val BOOK = Regex("""^(?:Enchanted Book \()?(.+?) (\d+|[IVXL]+)\)?(?: Book)?$""")
    private val ROMAN = mapOf("I" to 1, "II" to 2, "III" to 3, "IV" to 4, "V" to 5, "VI" to 6, "VII" to 7, "VIII" to 8, "IX" to 9, "X" to 10)

    private fun bookId(name: String): String? {
        val m = BOOK.find(name.trim()) ?: return null
        val lvl = m.groupValues[2].toIntOrNull() ?: ROMAN[m.groupValues[2]] ?: return null
        val base = m.groupValues[1].uppercase().replace(' ', '_')
        return listOf("ENCHANTMENT_${base}_$lvl", "ENCHANTMENT_ULTIMATE_${base}_$lvl").firstOrNull { CroesusPrices.cachedPrice(it) > 0 }
    }

    private fun idOf(name: String): String? = ItemsDb.idFor(name) ?: ItemsDb.idFor(name.trimStart { !it.isLetterOrDigit() }) ?: bookId(name)

    private fun onSacks(text: Component, now: Long) {
        if (ProfitTrackerKit.sackScreenOpen()) return
        val hovers = LinkedHashSet<String>()
        fun walk(c: Component) {
            (c.style.hoverEvent as? HoverEvent.ShowText)?.let { hovers += Garden.strip(it.value().string) }
            c.siblings.forEach(::walk)
        }
        walk(text)
        for (m in SACK_LINE.findAll(hovers.joinToString("\n"))) {
            if (m.groupValues[1] != "+") continue
            val n = num(m.groupValues[2]); if (n <= 0) continue
            val item = m.groupValues[3].trim()
            if (!ProfitTrackerKit.inSacks(idOf(item), *FARM_SACKS)) continue
            if (ProfitTrackerKit.isFishingLeak(idOf(item), now, 0L)) continue
            val rest = consumePending(item, n, now)
            if (rest > 0) add(Cat.CROPS, item, rest)
        }
    }

    private val FARM_SACKS = arrayOf("Agronomy", "Enchanted Agronomy", "Garden", "Flower", "Mutations")
    private var invSnap: HashMap<String, Int>? = null
    private var invSpare: HashMap<String, Int>? = null
    private val invNames = HashMap<String, String>()

    private fun readInventory(now: Long) {
        val mc = Minecraft.getInstance()
        val p = mc.player
        if (p == null || mc.curScreen != null) { invSnap = null; return }
        val cur = invSpare ?: HashMap()
        cur.clear()
        val names = invNames
        names.clear()
        for (i in 0 until 36) {
            val st = p.inventory.getItem(i)
            if (st.isEmpty) continue
            val id = ItemTools.getId(st) ?: continue
            cur[id] = (cur[id] ?: 0) + st.count
            if (id !in names) names[id] = TextStrip.plain(st.hoverName.string).trim()
        }
        val prev = invSnap
        invSnap = cur
        invSpare = prev
        if (prev == null) return
        for ((id, n) in cur) {
            val d = (n - (prev[id] ?: 0)).toLong()
            if (d <= 0 || !ProfitTrackerKit.inSacks(id, *FARM_SACKS)) continue
            val name = names[id] ?: continue
            if (ProfitTrackerKit.isFishingLeak(id, now, 0L)) continue
            val rest = consumePending(name, d, now)
            if (rest > 0) add(Cat.CROPS, name, rest)
        }
    }

    private fun add(cat: Cat, name: String, n: Long) {
        val k = cat.name + "|" + name
        for (t in listOf(data.session, data.total)) t.items[k] = (t.items[k] ?: 0L) + n
        lastActivityMs = System.currentTimeMillis()
        changed()
    }

    private fun count(k: String, n: Long = 1L) {
        for (t in listOf(data.session, data.total)) t.counts[k] = (t.counts[k] ?: 0L) + n
        lastActivityMs = System.currentTimeMillis()
        changed()
    }

    private fun changed() { dirty = true; version++ }

    private fun tick() {
        val now = System.currentTimeMillis()
        if (lastTickMs > 0 && now - lastActivityMs < S.gardenProfitAfkSec.coerceIn(10, 900) * 1000L) {
            val d = (now - lastTickMs).coerceIn(0, 2000)
            data.session.timeMs += d; data.total.timeMs += d; dirty = true
        }
        lastTickMs = now
        if (shown()) readInventory(now) else invSnap = null
        save(false)
    }

    fun priceOf(name: String): Double {
        val id = idOf(name) ?: return 0.0
        if (S.gardenProfitPriceMode == "NPC") return ItemsDb.npcSellPriceFor(id)
        CroesusPrices.bazaarPrice(id, S.gardenProfitPriceMode != "Insta Sell")?.let { if (it > 0) return it }
        return CroesusPrices.price(id)
    }

    private fun tracker(): Tracker = if (S.gardenProfitMode == "Total") data.total else data.session

    fun lines(): List<String> = VIEWS[0].lines()

    private fun buildLines(t: Tracker, price: (String) -> Double, view: View?, rareCount: Int, only: Cat?): List<String> {
        val rows = ProfitTrackerKit.sort(ProfitTrackerKit.mergeSources(t.items.mapNotNull { (k, n) ->
            val cat = runCatching { Cat.valueOf(k.substringBefore('|')) }.getOrNull() ?: return@mapNotNull null
            if (only != null && cat != only) return@mapNotNull null
            val name = k.substringAfter('|')
            Row(cat, name, n, price(name) * n)
        }), S.gardenProfitSort)
        val max = S.gardenProfitLines.coerceIn(5, 25)
        val scroll = view?.let { v -> v.scroll.coerceIn(0, (rows.size - max).coerceAtLeast(0)).also { v.scroll = it } } ?: 0
        val out = ArrayList<String>()
        out += "${Garden.legacy(S.gardenProfitColor)}§lFarming Profit §7(${only?.display ?: "Combined"},${S.gardenProfitMode})"
        if (scroll > 0) out += "§8  ▲ $scroll more"
        for (r in rows.drop(scroll).take(max)) {
            val v = if (r.value > 0) "§6${Garden.short(r.value)}" else ""
            out += ProfitTrackerKit.rowLine(r, v, ProfitTrackerKit.rarityColor(idOf(r.name)), S.gardenProfitShowSources)
        }
        val below = rows.size - scroll - max
        if (below > 0) out += "§8  ▼ $below more §7(scroll in inventory)"
        val counts = when (only) {
            Cat.PESTS -> listOf("Pests Killed"); Cat.VISITORS -> listOf("Visitors", "Copper", "Garden XP")
            Cat.RARE -> listOf("Rare Crops"); Cat.CROPS -> emptyList()
            null -> listOf("Pests Killed", "Visitors", "Copper", "Garden XP")
        }
        val ms = t.timeMs - (only?.let { t.catStartMs[it.name] } ?: 0L)
        for (c in counts) t.counts[c]?.let {
            val ph = perHour(it.toDouble(), ms)
            val rate = if (ph <= 0.0) "" else " §7(§f" + (if (ph < 10) "%.1f".format(ph) else Garden.short(ph)) + "§7/h)"
            out += "${COUNT_COLOR[c] ?: "§7"}$c §f${"%,d".format(it)}$rate"
        }
        val profit = rows.sumOf { it.value }
        val ph = perHour(profit, ms)
        out += "§7Playtime §f${fishmod.features.diana.DianaTracker.fmtTime(ms)}"
        if (t.feverMs > 0) out += "${Garden.legacy(S.gardenFeverColor)}Crop Fever §f${fishmod.features.diana.DianaTracker.fmtTime(t.feverMs)}"
        out += "§eProfit §6${Garden.short(profit)} §7(${Garden.short(ph)}/h)"
        out += "${Garden.legacy(S.gardenRareCropColor)}Rare Crops §f${"%,d".format(rareCount)}"
        return out
    }

    private val EXAMPLE_PRICES = mapOf("Enchanted Potato" to 280.0, "Compost" to 3500.0, "Pesterminator" to 120000.0)

    private fun exampleLines(only: Cat?): List<String> {
        val t = Tracker()
        for ((k, n) in listOf("CROPS|Enchanted Potato" to 960L, "PESTS|Compost" to 14L, "RARE|Pesterminator" to 1L)) t.items[k] = n
        t.counts["Pests Killed"] = 17; t.counts["Visitors"] = 22; t.counts["Copper"] = 4_800; t.counts["Garden XP"] = 9_100
        t.timeMs = 3_725_000L
        if (S.gardenFever) t.feverMs = 540_000L
        return buildLines(t, { EXAMPLE_PRICES[it] ?: 0.0 }, null, 7, only)
    }

    private val COUNT_COLOR = mapOf("Pests Killed" to "§c", "Visitors" to "§a", "Copper" to "§6", "Garden XP" to "§2", "Rare Crops" to "§d")

    private fun perHour(v: Double, ms: Long) = ProfitTrackerKit.perHour(v, ms)

    fun addFeverTime(ms: Long) { data.session.feverMs += ms; data.total.feverMs += ms; changed() }

    fun resetSession(msg: Boolean = true) { data.session = Tracker(); changed(); if (msg) FishMsg.send("§aFarming profit session reset.") }
    fun resetTotal() { data.total = Tracker(); changed(); FishMsg.send("§aFarming profit total reset.") }

    private fun load() {
        val f = File(FILE_PATH)
        if (!f.exists()) return
        try { data = GSON.fromJson(f.readText(), Persisted::class.java) ?: Persisted() }
        catch (e: Exception) { fishmod.utils.SafeFiles.quarantine(f, e); data = Persisted() }
    }

    private fun save(force: Boolean) {
        if (!dirty) return
        val now = System.currentTimeMillis()
        if (!force && now - lastSaveMs < 30_000L) return
        dirty = false; lastSaveMs = now
        val json = GSON.toJson(data)
        fishmod.utils.IoExecutor.execute { fishmod.utils.SafeFiles.writeAtomic(File(FILE_PATH), json) }
    }
}
