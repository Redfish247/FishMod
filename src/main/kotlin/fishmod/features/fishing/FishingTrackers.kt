package fishmod.features.fishing

import com.google.gson.Gson
import com.mojang.blaze3d.platform.InputConstants
import fishmod.compat.curScreen
import fishmod.features.FishModScreen.ButtonSetting
import fishmod.features.FishModScreen.DropdownSetting
import fishmod.features.FishModScreen.Column
import fishmod.features.FishModScreen.Feature
import fishmod.features.FishModScreen.InputIntSetting
import fishmod.features.FishModScreen.KeybindSetting
import fishmod.features.FishModScreen.SliderIntSetting
import fishmod.features.FishModScreen.ToggleSetting
import fishmod.utils.FishMsg
import fishmod.utils.IoExecutor
import fishmod.utils.SafeFiles
import fishmod.utils.debug.FishDiag
import fishmod.utils.events.FishEvents
import fishmod.utils.events.chatPlain
import fishmod.utils.events.interfaces.WorldHook
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper
import net.minecraft.client.KeyMapping
import java.io.File
import fishmod.features.fishing.FishingTrackerSettings as S

// Phase 3: sea creature, profit, efficiency, barn, festival and per-area trackers. All OFF by default.
// Every chat string here is adapted from Feesh and UNVERIFIED in game.
object FishingTrackers {
    private val FILE = File("config/fishmod/fishing_trackers.json")
    private const val SAVE_EVERY_TICKS = 200

    @JvmStatic lateinit var pauseKey: KeyMapping; private set
    private var ticks = 0
    private var castTicks = 0
    private const val CAST_POLL_TICKS = 5

    @JvmStatic
    fun init() {
        load()
        FishingTrackerHud.init()
        pauseKey = KeyMappingHelper.registerKeyMapping(
            KeyMapping("Pause Fishing Trackers", fishmod.compat.GLFW.KEYSYM, InputConstants.UNKNOWN.value, fishmod.utils.FishKeys.category()),
        )

        FishingEvents.seaCreature.register(SeaCreatureHook { e ->
            if (on()) { lastCatchMs = System.currentTimeMillis(); FishingTrackerStore.onCatch(e.creature, e.count, e.cocoon, e.location, e.atMs) }
        })
        FishingEvents.rareDrop.register(RareDropHook { d ->
            if (on()) {
                FishingTrackerStore.onDrop(d.itemName, d.price)
                queueDrop(sackKey(d.itemName), System.currentTimeMillis())
            }
        })
        FishEvents.chat.register { c ->
            if (on()) FishDiag.guard("FishingTrackers.1", "fishing tracker chat parse failed") {
                val plain = c.chatPlain
                if (plain.startsWith("[Sacks]")) onSacks(c) else onChat(plain)
            }
            false
        }
        FishEvents.worldChange.register(WorldHook { pendingDrops.clear(); invSnap = null; if (S.fishingTrackers && Fishing.enabled()) FishingTrackerStore.onWorldChange(); false })

        ClientTickEvents.END_CLIENT_TICK.register {
            while (pauseKey.consumeClick()) {
                if (!S.fishingTrackers || !Fishing.enabled()) continue
                val p = !FishingTrackerStore.paused
                FishingTrackerStore.setPaused(p)
                FishMsg.send(if (p) "§b[Fishing] §fTrackers paused" else "§b[Fishing] §fTrackers resumed")
            }
            if (on()) readInventory(System.currentTimeMillis()) else invSnap = null
            if (++castTicks >= CAST_POLL_TICKS) {
                castTicks = 0
                if (on() && FishingTrackerStore.hookLanded()) FishingTrackerStore.noteCast(System.currentTimeMillis())
            }
            if (++ticks >= SAVE_EVERY_TICKS) { ticks = 0; if (FishingTrackerStore.dirty) save() }
        }
        ClientLifecycleEvents.CLIENT_STOPPING.register { if (FishingTrackerStore.dirty) save(sync = true) }
    }

    private fun on() = S.fishingTrackers && Fishing.enabled() && Fishing.trackable()

    fun partyLine(total: Boolean): String? {
        if (!(S.fishingTrackers && Fishing.enabled())) return null
        val b = FishingTrackerStore.bucket(FishingTrackerStore.MAIN, total)
        val net = FishingTrackerStore.grossValue(b) - S.fishingCostPerCatch.toDouble() * b.catches
        val ms = if (total) b.activeMs else FishingTrackerStore.sessionElapsed(System.currentTimeMillis())
        return fishmod.features.ProfitTrackerKit.partyLine("Fishing", total, net, ms)
    }

    private val FISHING_SACKS = arrayOf("Fishing", "Enchanted Fishing", "Lava Fishing", "Bait", "Bronze Trophy Fishing", "Silver Trophy Fishing")
    private val SACK_LINE = Regex("""([+-])([\d,]+) ([^(\n]+)""")
    private val WS = Regex("""\s+""")
    private const val PENDING_MS = 180_000L
    private val pendingDrops = HashMap<String, MutableList<LongArray>>()
    private fun sackKey(name: String) = name.trimStart { !it.isLetterOrDigit() }.lowercase().replace(WS, " ")

    private fun queueDrop(key: String, now: Long) {
        val q = pendingDrops.getOrPut(key) { ArrayList() }
        q.removeAll { now - it[1] > PENDING_MS }
        q += longArrayOf(1L, now)
    }

    private fun onSacks(c: net.minecraft.network.chat.Component) {
        if (fishmod.features.ProfitTrackerKit.sackScreenOpen()) return
        val hovers = LinkedHashSet<String>()
        fun walk(x: net.minecraft.network.chat.Component) {
            (x.style.hoverEvent as? net.minecraft.network.chat.HoverEvent.ShowText)?.let { hovers += it.value().string.replace(fishmod.utils.FishConstants.STRIP_COLOR_REGEX, "") }
            x.siblings.forEach(::walk)
        }
        walk(c)
        val now = System.currentTimeMillis()
        for (m in SACK_LINE.findAll(hovers.joinToString("\n"))) {
            if (m.groupValues[1] != "+") continue
            var n = m.groupValues[2].replace(",", "").toLongOrNull() ?: continue
            val item = m.groupValues[3].trim()
            val id = fishmod.utils.networth.ItemsDb.idFor(item) ?: fishmod.utils.networth.ItemsDb.idFor(item.trimStart { !it.isLetterOrDigit() })
            if (!fishmod.features.ProfitTrackerKit.inSacks(id, *FISHING_SACKS)) continue
            pendingDrops[sackKey(item)]?.let { q ->
                q.removeAll { now - it[1] > PENDING_MS }
                val it = q.iterator()
                while (n > 0 && it.hasNext()) { val e = it.next(); val take = minOf(n, e[0]); n -= take; e[0] -= take; if (e[0] <= 0) it.remove() }
            }
            if (n > 0) FishingTrackerStore.onSackItem(item, n, n * unitPrice(id!!))
        }
    }

    private fun unitPrice(id: String): Double {
        val p = fishmod.pv.price.ItemPricer.price(id)
        return if (p > 0) p else fishmod.features.dungeon.trackers.CroesusPrices.price(id)
    }

    private var lastCatchMs = 0L
    private var invSnap: HashMap<String, Int>? = null
    private const val INV_WINDOW_MS = 4_000L
    private val RARE_IDS: Set<String> by lazy { (RareDrops.ITEMS + RareDrops.BOOKS + RareDrops.DYES).map { it.id }.toSet() }

    private fun readInventory(now: Long) {
        val mc = net.minecraft.client.Minecraft.getInstance()
        val p = mc.player
        if (p == null || mc.curScreen != null) { invSnap = null; return }
        val cur = HashMap<String, Int>()
        val names = HashMap<String, String>()
        for (i in 0 until 36) {
            val st = p.inventory.getItem(i)
            if (st.isEmpty) continue
            val id = fishmod.utils.data.ItemTools.getId(st) ?: continue
            cur[id] = (cur[id] ?: 0) + st.count
            names.putIfAbsent(id, fishmod.utils.TextStrip.plain(st.hoverName.string).trim())
        }
        val prev = invSnap
        invSnap = cur
        if (prev == null || now - lastCatchMs > INV_WINDOW_MS) return
        for ((id, n) in cur) {
            val d = (n - (prev[id] ?: 0)).toLong()
            if (d <= 0 || id in RARE_IDS || fishmod.features.ProfitTrackerKit.inSacks(id, *FISHING_SACKS)) continue
            val name = names[id] ?: continue
            if (name.endsWith("Bait", true)) continue
            var left = d
            pendingDrops[sackKey(name)]?.let { q ->
                q.removeAll { now - it[1] > PENDING_MS }
                val it = q.iterator()
                while (left > 0 && it.hasNext()) { val e = it.next(); val take = minOf(left, e[0]); left -= take; e[0] -= take; if (e[0] <= 0) it.remove() }
            }
            if (left <= 0) continue
            fishmod.utils.debug.FishDebug.LOGGER.debug("[FishingTracker] inventory drop {} x{} id={}", name, left, id)
            FishingTrackerStore.onSackItem(name, left, left * unitPrice(id))
        }
    }

    private fun onChat(p: String) {
        if (p.isEmpty()) return
        val now = System.currentTimeMillis()
        if (p == FishingTrackerMath.FESTIVAL_ENDED) { FishingTrackerStore.onFestivalEnd(); return }
        if (p == FishingTrackerMath.BARN_FULL) { FishingTrackerStore.onBarnFull(); return }
        for (a in FishingTrackerAreas.ALL) {
            val parse = a.line ?: continue
            if (!a.inArea(Fishing.location())) continue
            val line = parse(p) ?: continue
            FishingTrackerStore.onLine(a.id, line, now)
            return
        }
    }

    private fun load() {
        if (!FILE.exists()) return
        try {
            FILE.reader().use { r -> Gson().fromJson(r, FishingTotals::class.java)?.let { FishingTrackerStore.totals = it } }
        } catch (e: Exception) {
            FishDiag.fail("FishingTrackers.2", "fishing tracker file unreadable", e)
            SafeFiles.quarantine(FILE, e)
        }
    }

    private fun save(sync: Boolean = false) {
        FishingTrackerStore.dirty = false
        val json = Gson().toJson(FishingTrackerStore.totals)
        val job = Runnable { FishDiag.guard("FishingTrackers.3", "fishing tracker file write failed") { SafeFiles.writeAtomic(FILE, json) } }
        if (sync) job.run() else IoExecutor.execute(job)
    }

    fun addMenu(col: Column) {
        val f = Feature("Fishing Trackers", S::class.java, "fishingTrackers")
        f.sub.add(ButtonSetting("Show", "Session or Total numbers on every tracker HUD", { S.fishingTrackerMode }, Runnable {
            S.fishingTrackerMode = if (S.fishingTrackerMode == "Total") "Session" else "Total"
            FishingTrackerStore.version++
        }))
        f.sub.add(ButtonSetting("Show When", "Both = on a fishing island and rod cast in the last 60 s; Either = one of them", { S.fishingShowWhen }, Runnable {
            S.fishingShowWhen = if (S.fishingShowWhen == "Either") "Both" else "Either"
        }))
        f.sub.add(SliderIntSetting("Max Rows", "Rows per tracker list", S::class.java, "fishingTrackerLines", 1, 30).gatedBy { S.fishingScHud || S.fishingProfitHud || S.fishingAreaHud })
        f.sub.add(ToggleSetting("Sea Creature Tracker", "Counts per creature with percent, double hooks and cocoons", S::class.java, "fishingScHud"))
        f.sub.add(ToggleSetting("Profit Tracker", "Rare drop value, costs, net and coins per hour", S::class.java, "fishingProfitHud"))
        f.sub.add(DropdownSetting("Bazaar Price", "Price used for bazaar items; AH items use their lowest BIN", arrayOf("Sell Offer", "Insta Sell", "NPC"), { S.fishingPriceMode }, { v -> S.fishingPriceMode = v; FishingTrackerStore.version++ }).gatedBy { S.fishingProfitHud })
        f.sub.add(InputIntSetting("Cost Per Catch", "Coins spent per sea creature (bait), subtracted from profit", S::class.java, "fishingCostPerCatch").gatedBy { S.fishingProfitHud })
        f.sub.add(ToggleSetting("Efficiency Tracker", "Sea creatures and catches per hour", S::class.java, "fishingEffHud"))
        f.sub.add(ToggleSetting("Barn Fishing Timer", "Time and count since you started filling the barn", S::class.java, "fishingBarnHud"))
        f.sub.add(SliderIntSetting("Barn Warning (s)", "Barn timer turns red after this long", S::class.java, "fishingBarnSeconds", 30, 900, 30).gatedBy { S.fishingBarnHud })
        f.sub.add(ToggleSetting("Fishing Festival Tracker", "Sharks caught during the festival", S::class.java, "fishingFestivalHud"))
        f.sub.add(ToggleSetting("Area Trackers", "Rare creatures and drops of the world you are in (Crimson Isle, Bayou, Lotus Atoll, ...)", S::class.java, "fishingAreaHud"))
        f.sub.add(ToggleSetting("Treasure Tracker", "Treasure catches in the area HUD (any world)", S::class.java, "fishingAreaTreasure").gatedBy { S.fishingAreaHud })
        f.sub.add(ToggleSetting("Archfiend Dice Tracker", "Dice rolls and net coins in the area HUD, after a roll", S::class.java, "fishingAreaDice").gatedBy { S.fishingAreaHud })
        f.sub.add(KeybindSetting("Pause Key", "Pause or resume every fishing tracker", { pauseKey }))
        f.sub.add(ButtonSetting("Reset Session", "Clear session numbers", "Reset", Runnable { FishingTrackerStore.resetSession() }))
        f.sub.add(ButtonSetting("Reset Total", "Clear saved total numbers", "Reset", Runnable { FishingTrackerStore.resetTotal(); save() }))
        col.features.add(f)
    }

    fun describe(name: String): String? = when (name) {
        "Fishing Trackers" -> "Sea creature, profit, efficiency, barn, festival and per-area trackers (all HUDs off by default)"
        else -> null
    }
}
