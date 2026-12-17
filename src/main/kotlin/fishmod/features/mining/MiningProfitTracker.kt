package fishmod.features.mining
import fishmod.compat.curScreen

import com.google.gson.GsonBuilder
import fishmod.features.FishHudEditor
import fishmod.features.ProfitTrackerKit
import fishmod.features.ProfitTrackerKit.Row
import fishmod.features.dungeon.trackers.CroesusPrices
import fishmod.utils.FishMsg
import fishmod.utils.SkyblockLocation
import fishmod.utils.TextStrip
import fishmod.utils.data.ItemTools
import fishmod.utils.events.FishEvents
import fishmod.utils.networth.ItemsDb
import fishmod.utils.debug.FishDiag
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
import net.minecraft.world.InteractionResult
import net.minecraft.world.level.block.AbstractChestBlock
import net.fabricmc.fabric.api.event.player.UseBlockCallback
import java.io.File
import fishmod.features.mining.MiningSettings as S

object MiningProfitTracker {

    enum class Cat(val display: String, override val color: String, override val short: String) : ProfitTrackerKit.Cat {
        CORPSES("Corpses", "§b", "Corpse"), MINING("Mining", "§a", "Mined"), FOSSIL("Fossil Excavator", "§6", "Fossil"),
        NUCLEUS("Nucleus Runs", "§5", "Nucleus"), CHEST("Powder Chests", "§e", "Chest");
        companion object { fun of(s: String) = entries.firstOrNull { it.display == s } }
    }

    val CATEGORIES = arrayOf("Combined") + Cat.entries.map { it.display }
    val SORTS = arrayOf("Most Profit", "Least Profit", "Category")

    class Tracker {
        var items: MutableMap<String, Long> = LinkedHashMap()
        var counts: MutableMap<String, Long> = LinkedHashMap()
        var timeMs = 0L
        var catStartMs: MutableMap<String, Long> = LinkedHashMap()
    }
    private class Persisted { var session = Tracker(); var total = Tracker() }

    private const val FILE_PATH = "config/fishmod/mining_profit.json"
    private val GSON = GsonBuilder().setPrettyPrinting().create()
    private var data = Persisted()
    private var dirty = false
    private var lastSaveMs = 0L
    var version = 0; private set

    private val CORPSE = Regex("""^\s*(LAPIS|UMBER|TUNGSTEN|VANGUARD) CORPSE LOOT!""")
    private val CORPSE_KEY = mapOf("UMBER" to "Umber Key", "TUNGSTEN" to "Tungsten Key", "VANGUARD" to "Skeleton Key")
    private val KEY_ID = mapOf("Umber Key" to "UMBER_KEY", "Tungsten Key" to "TUNGSTEN_KEY", "Skeleton Key" to "SKELETON_KEY")
    private val BAR = Regex("""^▬{20,}$""")
    private val ITEM = Regex("""^\s{2,}[☠✦+]?\s*(.+?)(?:\s+x([\d,]+))?\s*$""")
    private val SACK_LINE = Regex("""([+-])([\d,]+) ([^(\n]+)""")
    private val MINING_SACKS = arrayOf("Mining", "Enchanted Mining", "Gemstone", "Crystal Hollows", "Dwarven")
    private val SKIP = setOf("REWARDS", "LOOT", "CHEST LOCKPICKED", "LOOT CHEST COLLECTED")

    private var lootCat: Cat? = null
    private var lootEndMs = 0L
    private var lastCat: Cat? = null
    private var lastLootMs = 0L
    private var lastActivityMs = 0L
    private var lastBreakMs = 0L
    private var lastChestMs = 0L
    private var lastTickMs = 0L

    fun init() {
        load()
        ProfitTrackerKit.registerEdit("miningtracker", "mining profit", Cat.MINING, Cat.entries.toTypedArray(), { data.session.items.keys + data.total.items.keys }) { c, n, v -> add(c, n, v) }
        ClientTickEvents.END_CLIENT_TICK.register { tick() }
        ClientLifecycleEvents.CLIENT_STOPPING.register { save(true) }
        FishEvents.worldChange.register { save(true); lootCat = null; lootPending.clear(); sackMined.clear(); powderSeen.clear(); false }
        FishEvents.chat.register { text ->
            if (S.miningProfit && Mining.inMiningIsland()) onChat(text)
            false
        }
        Mining.breakListeners += Mining.BreakListener { _, _, _ -> lastActivityMs = System.currentTimeMillis(); lastBreakMs = lastActivityMs }

        UseBlockCallback.EVENT.register(UseBlockCallback { _, level, _, hit ->
            if (S.miningProfit && Mining.inMiningIsland() && level.getBlockState(hit.blockPos).block is AbstractChestBlock<*>) {
                lastChestMs = System.currentTimeMillis(); lastActivityMs = lastChestMs
            }
            InteractionResult.PASS
        })

        registerViews()
    }

    private fun onChat(text: Component) {
        val s = Mining.strip(text.string)
        val now = System.currentTimeMillis()
        if (s.startsWith("[Sacks]")) { onSacks(text, now); return }
        CORPSE.find(s)?.let {
            startLoot(Cat.CORPSES, "Corpses", it.groupValues[1].lowercase().replaceFirstChar(Char::uppercase) + " Corpses")
            CORPSE_KEY[it.groupValues[1]]?.let { key -> add(Cat.CORPSES, key, -1) }
            return
        }
        when {
            s.contains("EXCAVATION COMPLETE") -> { startLoot(Cat.FOSSIL, "Excavations", null); return }
            s.contains("CRYSTAL NUCLEUS LOOT BUNDLE") -> { startLoot(Cat.NUCLEUS, "Nucleus Runs", null); return }
            s.trim() == "CHEST LOCKPICKED" -> { startLoot(Cat.CHEST, "Powder Chests", null); return }
        }
        val cat = lootCat ?: return
        if (now > lootEndMs || BAR.matches(s.trim())) { endLoot(); return }
        val m = ITEM.find(s) ?: return
        val name = m.groupValues[1].trim()
        if (name.isEmpty() || name in SKIP || name.endsWith("!") || name.endsWith(":")) return
        val n = m.groupValues[2].replace(",", "").toLongOrNull() ?: 1L
        if (cat == Cat.CORPSES && (s.contains('%') || s.contains("Omelette") || name.contains("Powder"))) fishmod.utils.debug.FishDebug.LOGGER.info("[MiningProfit] corpse loot line: '{}'", s)
        if (name.endsWith("Powder") && m.groupValues[2].isNotEmpty()) { chatPowder[name] = longArrayOf((chatPowder[name]?.get(0) ?: 0L) + n, now); return }
        if (!trackable(name) || name.endsWith("Powder")) return
        add(cat, name, n)
        val early = consume(sackMined, norm(name), n, now)
        if (early > 0) add(Cat.MINING, name, -early)
        queuePending(lootPending, norm(name), longArrayOf(n - early, now), now)
    }

    private fun queuePending(map: HashMap<String, MutableList<LongArray>>, key: String, e: LongArray, now: Long) {
        val q = map.getOrPut(key) { ArrayList() }
        q.removeAll { now - it[1] > PENDING_MS }
        q += e
    }

    private val lootPending = HashMap<String, MutableList<LongArray>>()
    private val sackMined = HashMap<String, MutableList<LongArray>>()
    private const val PENDING_MS = 180_000L
    private val WS = Regex("""\s+""")
    private fun norm(name: String) = name.trimStart { !it.isLetterOrDigit() }.lowercase().replace(WS, " ")

    private fun consume(map: HashMap<String, MutableList<LongArray>>, key: String, n: Long, now: Long): Long {
        val q = map[key] ?: return 0L
        q.removeAll { now - it[1] > PENDING_MS }
        var left = n
        val it = q.iterator()
        while (left > 0 && it.hasNext()) {
            val e = it.next()
            val take = minOf(left, e[0]); left -= take; e[0] -= take
            if (e[0] <= 0) it.remove()
        }
        return n - left
    }

    private fun consumePending(item: String, n: Long, now: Long): Long {
        val q = lootPending[norm(item)] ?: return n
        q.removeAll { now - it[1] > PENDING_MS }
        var left = n
        val it = q.iterator()
        while (left > 0 && it.hasNext()) {
            val e = it.next()
            val take = minOf(left, e[0]); left -= take; e[0] -= take
            if (e[0] <= 0) it.remove()
        }
        return left
    }

    private fun trackable(name: String) = name.endsWith("Powder") || name.startsWith("Enchanted Book") || idOf(name) != null

    private val GEM = Regex("""(Rough|Flawed|Fine|Flawless|Perfect) (\w+) Gemstone$""")

    private fun idOf(name: String): String? =
        GEM.find(name)?.let { "${it.groupValues[1].uppercase()}_${it.groupValues[2].uppercase()}_GEM" } ?: ItemsDb.idFor(name) ?: ItemsDb.idFor(name.trimStart { !it.isLetterOrDigit() })

    private fun startLoot(cat: Cat, countKey: String, sub: String?) {
        endLoot()
        lootCat = cat; lootEndMs = System.currentTimeMillis() + 3000
        count(countKey); sub?.let { count(it) }
    }

    private fun endLoot() {
        lootCat?.let { lastCat = it; lastLootMs = System.currentTimeMillis() }
        lootCat = null
    }

    private fun onSacks(text: Component, now: Long) {
        if (ProfitTrackerKit.sackScreenOpen()) return
        val hovers = LinkedHashSet<String>()
        fun walk(c: Component) {
            (c.style.hoverEvent as? HoverEvent.ShowText)?.let { hovers += Mining.strip(it.value().string) }
            c.siblings.forEach(::walk)
        }
        walk(text)
        val net = LinkedHashMap<String, Long>()
        for (m in SACK_LINE.findAll(hovers.joinToString("\n"))) {
            val n = m.groupValues[2].replace(",", "").toLongOrNull() ?: continue
            val item = m.groupValues[3].trim()
            if (item.endsWith("Powder")) continue
            net[item] = (net[item] ?: 0L) + if (m.groupValues[1] == "-") -n else n
        }
        inferGemCompaction(net, now)
        if (net.values.any { it < 0 }) fishmod.utils.debug.FishDebug.LOGGER.info("[MiningProfit] sack net with removals: {} (hovers={})", net, hovers.size)
        for ((item, delta) in net) {
            if (!ProfitTrackerKit.inSacks(idOf(item), *MINING_SACKS) && !(delta < 0 && data.session.items.containsKey(Cat.MINING.name + "|" + item))) {
                if (delta < 0) fishmod.utils.debug.FishDebug.LOGGER.info("[MiningProfit] removal of '{}' skipped: not in mining sacks (id={})", item, idOf(item))
                continue
            }
            if (ProfitTrackerKit.isFishingLeak(idOf(item), now, lastBreakMs)) continue
            if (delta < 0) {
                val left = delta + consume(inferredGone, norm(item), -delta, now)
                if (left < 0) { add(Cat.MINING, item, left); queuePending(shownGone, norm(item), longArrayOf(-left, now), now) }
                continue
            }
            val n = delta
            val rest = consumePending(item, n, now)
            if (rest > 0) {
                add(Cat.MINING, item, rest)
                queuePending(sackMined, norm(item), longArrayOf(rest, now), now)
            }
        }
    }

    private val GEM_TIERS = listOf("Rough", "Flawed", "Fine", "Flawless", "Perfect")
    private val GEM_RATIO = longArrayOf(80, 80, 80, 5)

    private val inferredGone = HashMap<String, MutableList<LongArray>>()
    private val shownGone = HashMap<String, MutableList<LongArray>>()

    private fun inferGemCompaction(net: LinkedHashMap<String, Long>, now: Long) {
        for ((item, added) in net) {
            val looted = lootPending[norm(item)]?.filter { now - it[1] <= PENDING_MS }?.sumOf { it[0] } ?: 0L
            val delta = added - looted
            if (delta <= 0) continue
            val g = GEM.find(item) ?: continue
            val tier = GEM_TIERS.indexOf(g.groupValues[1])
            if (tier <= 1) continue
            val lower = item.replace("${g.groupValues[1]} ${g.groupValues[2]}", "${GEM_TIERS[tier - 1]} ${g.groupValues[2]}")
            val inMsg = net[lower] ?: 0L
            if (inMsg < 0) continue
            val want = delta * GEM_RATIO[tier - 1]
            val pool = (data.session.items[Cat.MINING.name + "|" + lower] ?: 0L) + inMsg
            val take = minOf(want - consume(shownGone, norm(lower), want, now), pool)
            if (take <= 0) continue
            add(Cat.MINING, lower, -take)
            queuePending(inferredGone, norm(lower), longArrayOf(take, now), now)
            fishmod.utils.debug.FishDebug.LOGGER.info("[MiningProfit] inferred gem compaction: +{} {} used {} {}", delta, item, take, lower)
        }
    }

    private fun add(cat: Cat, name: String, n: Long) {
        val k = cat.name + "|" + name
        for (t in listOf(data.session, data.total)) t.items[k] = (t.items[k] ?: 0L) + n
        lastActivityMs = System.currentTimeMillis()
        changed()
    }

    private fun count(k: String) {
        for (t in listOf(data.session, data.total)) t.counts[k] = (t.counts[k] ?: 0L) + 1
        lastActivityMs = System.currentTimeMillis()
        changed()
    }

    private val POWDER = Regex("""^(Mithril|Gemstone|Glacite): ([\d,]+)$""")
    private val POWDER_COLOR = mapOf("Glacite Powder" to "§b", "Mithril Powder" to "§2", "Gemstone Powder" to "§d")
    private val powderSeen = HashMap<String, Long>()
    private val chatPowder = HashMap<String, LongArray>()
    private var tickN = 0

    private fun readPowder(now: Long) {
        for (l in Mining.tabWidget("Powders:")) {
            val m = POWDER.find(l) ?: continue
            val v = m.groupValues[2].replace(",", "").toLongOrNull() ?: continue
            val key = m.groupValues[1] + " Powder"
            val prev = powderSeen.put(key, v) ?: continue
            if (v <= prev) continue
            val cat = lootCat ?: lastCat?.takeIf { now - lastLootMs < 10_000 } ?: Cat.MINING
            var d = v - prev
            val said = chatPowder.remove(key)?.takeIf { now - it[1] < 15_000 }?.get(0)
            if (said != null && cat != Cat.MINING && d > said * 3) {
                fishmod.utils.debug.FishDebug.LOGGER.info("[MiningProfit] {} tab delta {} vs chat {} for {}, using chat", key, d, said, cat)
                d = said
            }
            add(cat, key, d)
        }
    }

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
        val chestOpen = now - lastChestMs <= 3000
        if (prev == null) return
        val active = now - lastBreakMs <= 3000 || chestOpen
        val cat = if (chestOpen && lastChestMs >= lastBreakMs) Cat.CHEST else Cat.MINING
        for ((id, n) in cur) {
            val d = (n - (prev[id] ?: 0)).toLong()
            if (d <= 0 || (!active && id != "PREHISTORIC_EGG") || (id.startsWith("ENCHANTED_") && cat == Cat.MINING)) continue
            val name = names[id] ?: continue
            if (!trackable(name)) {
                fishmod.utils.debug.FishDebug.LOGGER.debug("[MiningProfit] inventory gain '{}' x{} (id={}) not trackable, no price id", name, d, id)
                continue
            }
            val rest = consumePending(name, d, now)
            if (rest > 0) add(cat, name, rest)
        }
    }

    private fun changed() { dirty = true; version++ }

    private fun tick() {
        val now = System.currentTimeMillis()
        if (lastTickMs > 0 && now - lastActivityMs < S.miningProfitAfkSec.coerceIn(10, 900) * 1000L) {
            val d = (now - lastTickMs).coerceIn(0, 2000)
            data.session.timeMs += d; data.total.timeMs += d; dirty = true
        }
        lastTickMs = now
        if (lootCat != null && now > lootEndMs) endLoot()
        if (S.miningProfit && Mining.inMiningIsland()) { readInventory(now); if (tickN++ % 20 == 0) readPowder(now) }
        save(false)
    }

    fun priceOf(name: String): Double {
        if (name.endsWith("Powder") || (S.miningProfitIgnoreKeys && name in KEY_ID)) return 0.0
        val id = KEY_ID[name] ?: idOf(name) ?: return 0.0
        if (S.miningProfitPriceMode == "NPC") return ItemsDb.npcSellPriceFor(id)
        CroesusPrices.bazaarPrice(id, S.miningProfitPriceMode != "Insta Sell")?.let { if (it > 0) return it }
        val p = CroesusPrices.price(id)
        return p
    }

    fun partyLine(total: Boolean): String? =
        if (!S.miningProfit) null else ProfitTrackerKit.partyLine("Mining", total, profitOf(!total), (if (total) data.total else data.session).timeMs)

    fun profitOf(session: Boolean): Double = (if (session) data.session else data.total).items.entries.sumOf { (k, n) ->
        val name = k.substringAfter('|'); if (name.endsWith("Powder")) 0.0 else priceOf(name) * n }
    fun totalItems(): Map<String, Long> = data.total.items.entries.associate { it.key.substringAfter('|') to it.value }
    fun totalCount(k: String): Long = data.total.counts[k] ?: 0L

    private fun tracker(): Tracker = if (S.miningProfitMode == "Total") data.total else data.session

    private class View(val name: String, val id: String, val cat: () -> Cat?, val on: () -> Boolean, val area: () -> Boolean,
                       val x: () -> Int, val sx: (Int) -> Unit, val y: () -> Int, val sy: (Int) -> Unit, val sc: () -> Double, val ssc: (Double) -> Unit) {
        var scroll = 0
        val cache = ProfitTrackerKit.LineCache()
        fun lines() = cache.get(version) { buildLines(tracker(), ::priceOf, this, cat()) }
        fun shown() = S.miningProfit && on() && area()
        fun over(mx: Double, my: Double): Boolean {
            val lx = (mx - x()) / sc(); val ly = (my - y()) / sc()
            return lx in 0.0..220.0 && ly >= 0 && ly <= (S.miningProfitLines + 4) * 10
        }
    }

    private fun split(cat: Cat, on: () -> Boolean, area: () -> Boolean, x: () -> Int, sx: (Int) -> Unit, y: () -> Int, sy: (Int) -> Unit, sc: () -> Double, ssc: (Double) -> Unit) =
        View("Mining Profit: " + cat.display, "mining_profit_" + cat.name.lowercase(), { cat }, { S.miningProfitSplit && on() }, area, x, sx, y, sy, sc, ssc)

    private val VIEWS = listOf(
        View("Mining Profit", "mining_profit", { Cat.of(S.miningProfitCategory) }, { !S.miningProfitSplit }, { Mining.inMiningIsland() },
            { S.miningProfitHudX }, { S.miningProfitHudX = it }, { S.miningProfitHudY }, { S.miningProfitHudY = it }, { S.miningProfitHudScale }, { S.miningProfitHudScale = it }),
        split(Cat.MINING, { S.mpMiningOn }, { SkyblockLocation.`in`(SkyblockLocation.DWARVEN_MINES) }, { S.mpMiningX }, { S.mpMiningX = it }, { S.mpMiningY }, { S.mpMiningY = it }, { S.mpMiningScale }, { S.mpMiningScale = it }),
        split(Cat.CORPSES, { S.mpCorpseOn }, { Mining.inShaft() }, { S.mpCorpseX }, { S.mpCorpseX = it }, { S.mpCorpseY }, { S.mpCorpseY = it }, { S.mpCorpseScale }, { S.mpCorpseScale = it }),
        split(Cat.NUCLEUS, { S.mpNucleusOn }, { Mining.inHollows() && Mining.area.contains("Crystal Nucleus") }, { S.mpNucleusX }, { S.mpNucleusX = it }, { S.mpNucleusY }, { S.mpNucleusY = it }, { S.mpNucleusScale }, { S.mpNucleusScale = it }),
        split(Cat.FOSSIL, { S.mpFossilOn }, { Mining.inTunnels() }, { S.mpFossilX }, { S.mpFossilX = it }, { S.mpFossilY }, { S.mpFossilY = it }, { S.mpFossilScale }, { S.mpFossilScale = it }),
        split(Cat.CHEST, { S.mpChestOn }, { Mining.inHollows() }, { S.mpChestX }, { S.mpChestX = it }, { S.mpChestY }, { S.mpChestY = it }, { S.mpChestScale }, { S.mpChestScale = it }))

    fun lines(): List<String> = VIEWS[0].lines()

    private fun registerViews() {
        for (v in VIEWS) {
            FishHudEditor.register(v.name, { v.x() }, { v.sx(it) }, { v.y() }, { v.sy(it) }, 180, 120, { v.sc() }, { v.ssc(it) }) { S.miningProfit && v.on() }
            fishmod.features.HudPreview.register(v.name) { MiningHuds.exampleOf(exampleLines(v.cat())) }
            if (v !== VIEWS[0]) FishHudEditor.onlyWhen(v.name) { v.area() }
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
                    if (S.miningProfitMode != "Total")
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

    private fun buildLines(t: Tracker, price: (String) -> Double, view: View?, only: Cat?): List<String> {
        val rows = ProfitTrackerKit.sort(ProfitTrackerKit.mergeSources(t.items.mapNotNull { (k, n) ->
            val cat = runCatching { Cat.valueOf(k.substringBefore('|')) }.getOrNull() ?: return@mapNotNull null
            if (only != null && cat != only) return@mapNotNull null
            val name = k.substringAfter('|')
            if (name.endsWith("Powder")) return@mapNotNull null
            Row(cat, name, n, price(name) * n)
        }), S.miningProfitSort)
        val max = S.miningProfitLines.coerceIn(5, 25)
        val scroll = view?.let { v -> v.scroll.coerceIn(0, (rows.size - max).coerceAtLeast(0)).also { v.scroll = it } } ?: 0
        val out = ArrayList<String>()
        out += "§e§lMining Profit §7(${only?.display ?: "Combined"}, ${S.miningProfitMode})"
        if (scroll > 0) out += "§8  ▲ $scroll more"
        for (r in rows.drop(scroll).take(max)) {
            val v = if (r.value > 0) "§6${Mining.short(r.value)}" else if (r.value < 0) "§c-${Mining.short(-r.value)}" else ""
            out += ProfitTrackerKit.rowLine(r, v, ProfitTrackerKit.rarityColor(idOf(r.name)), S.miningProfitShowSources)
        }
        val below = rows.size - scroll - max
        if (below > 0) out += "§8  ▼ $below more §7(scroll in inventory)"
        val counts = when (only) {
            Cat.CORPSES -> listOf("Corpses"); Cat.FOSSIL -> listOf("Excavations"); Cat.NUCLEUS -> listOf("Nucleus Runs")
            Cat.CHEST -> listOf("Powder Chests"); Cat.MINING -> emptyList()
            null -> listOf("Corpses", "Nucleus Runs", "Excavations", "Powder Chests")
        }
        for (c in counts) t.counts[c]?.let {
            val extra = if (only == null && c == "Corpses") " §7(§6${Mining.short(rows.filter { r -> r.cat == Cat.CORPSES }.sumOf { r -> r.value })}§7)" else ""
            out += "§7$c §f${"%,d".format(it)}$extra"
        }
        val ms = t.timeMs - (only?.let { t.catStartMs[it.name] } ?: 0L)
        if (S.miningProfitShowPowder) {
            val powder = HashMap<String, Long>()
            for ((k, n) in t.items) {
                val name = k.substringAfter('|')
                if (!name.endsWith("Powder")) continue
                if (only != null && !k.startsWith(only.name + "|")) continue
                powder[name] = (powder[name] ?: 0L) + n
            }
            for ((name, n) in powder.entries.sortedBy { it.key })
                out += "${POWDER_COLOR[name] ?: "§7"}$name §f${"%,d".format(n)} §7(${Mining.short(perHour(n.toDouble(), ms))}/h)"
        }
        val profit = rows.sumOf { it.value }
        val ph = perHour(profit, ms)
        out += "§7Playtime §f${fishmod.features.diana.DianaTracker.fmtTime(ms)}"
        out += "§eProfit §6${Mining.short(profit)} §7(${Mining.short(ph)}/h)"
        return out
    }

    private fun perHour(v: Double, ms: Long) = ProfitTrackerKit.perHour(v, ms)

    private val EXAMPLE_PRICES = mapOf("Enchanted Mithril" to 1500.0, "Refined Titanium" to 32000.0, "Flawless Ruby Gemstone" to 90000.0, "Umber Key" to -45000.0)

    private fun exampleLines(only: Cat?): List<String> {
        val t = Tracker()
        for ((k, n) in listOf("MINING|Enchanted Mithril" to 640L, "MINING|Refined Titanium" to 12L, "NUCLEUS|Flawless Ruby Gemstone" to 3L,
            "CORPSES|Umber Key" to -2L, "MINING|Mithril Powder" to 24_500L)) t.items[k] = n
        t.counts["Corpses"] = 2; t.counts["Nucleus Runs"] = 3; t.counts["Excavations"] = 1; t.counts["Powder Chests"] = 5
        t.timeMs = 3_725_000L
        return buildLines(t, { EXAMPLE_PRICES[it] ?: 0.0 }, null, only)
    }

    fun resetSession(msg: Boolean = true) { data.session = Tracker(); changed(); if (msg) FishMsg.send("§aMining profit session reset.") }
    private val COUNT_KEY = mapOf(Cat.CORPSES to "Corpses", Cat.NUCLEUS to "Nucleus Runs", Cat.FOSSIL to "Excavations", Cat.CHEST to "Powder Chests")

    private fun resetCat(c: Cat?) {
        if (c == null) { resetSession(); return }
        data.session.items.keys.removeIf { it.startsWith(c.name + "|") }
        COUNT_KEY[c]?.let { data.session.counts.remove(it) }
        data.session.catStartMs[c.name] = data.session.timeMs
        changed()
        FishMsg.send("§aMining profit ${c.display} session reset.")
    }

    fun resetTotal() { data.total = Tracker(); changed(); FishMsg.send("§aMining profit total reset.") }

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
