package fishmod.features.slayer

import fishmod.utils.events.chatPlain
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.reflect.TypeToken
import fishmod.features.dungeon.trackers.CroesusPrices
import fishmod.utils.FishConstants
import fishmod.utils.config.values.FishSettings
import fishmod.utils.debug.FishDiag
import fishmod.utils.events.FishEvents
import fishmod.utils.networth.ItemsDb
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents
import java.io.File
import java.lang.reflect.Type
import java.util.regex.Pattern

// Slayer drop-value / coins-per-hour tracker, a close port of SkyHanni's "<Boss> Profit Tracker".
object SlayerProfitTracker {

    private const val MAX_TICK_MS = 2_000L
    private const val FILE_PATH = "config/fishmod/slayer_profit.json"
    private const val MOB_COIN_CAP = 100_000L
    private const val SPAWN_COST_CAP = 350_000L
    private const val QUEST_START_WINDOW_MS = 8_000L
    private const val RESET_CONFIRM_MS = 3_000L
    private const val COINS_ROW = "Mob Kill Coins"
    private val GSON: Gson = GsonBuilder().setPrettyPrinting().create()

    private val DROP_LINE = Pattern.compile("^(?:[A-Z]{3,} )+DROP! (?!.* just found )\\(?(?:([\\d,]+)x )?(.+?)\\)?(?: \\([\\d.,]+% Chance\\))?(?: \\(\\+.*)?$")
    private val LEADING_GLYPHS = Regex("^[^\\p{L}\\p{N}]+")
    private val SACK_PICKUP = Pattern.compile("^\\+\\s*([\\d,]+)\\s+([A-Za-z'’. ]+?)(?:\\s*\\(.*\\))?$")
    private val AUTO_SLAYER_BANK = Pattern.compile("Took ([\\d,.]+[kmb]?) coins from your bank for auto-slayer")

    private val writeExecutor = fishmod.utils.IoExecutor
    private val lock = Any()

    private class Data {
        var drops: MutableMap<String, Long> = LinkedHashMap()
        var bosses: Int = 0
        var spawnCost: Long = 0
        var mobKillCoins: Long = 0
        var mobKillCoinHits: Long = 0
        var activeMs: Long = 0
    }

    private var total: MutableMap<String, Data> = HashMap()
    private val session: MutableMap<String, Data> = HashMap()
    private var hidden: MutableMap<String, MutableSet<String>> = HashMap()

    private var lastTickMs = 0L
    private var lastActivityMs = 0L
    private var idlePaused = false
    private var lastPriceRefresh = 0L
    private var lastPurse = -1.0
    private var lastQuestStartMs = 0L
    private var resetArmedAt = 0L

    private fun idleMs(): Long = FishSettings.slayerProfitIdleSeconds.coerceIn(10, 3600) * 1000L
    fun sessionMode(): Boolean = FishSettings.slayerProfitDisplayMode.equals("This Session", true)
    private fun countKillCoins(): Boolean = FishSettings.slayerProfitCountKillCoins

    private fun key(type: SlayerType, tier: Int): String = "${type.name} $tier"
    private fun curKey(): String? {
        val t = SlayerManager.type ?: return null
        return key(t, SlayerManager.tier)
    }

    private fun bothData(k: String): Pair<Data, Data> = synchronized(lock) {
        total.getOrPut(k) { Data() } to session.getOrPut(k) { Data() }
    }

    private fun viewMap(): MutableMap<String, Data> = if (sessionMode()) session else total
    private fun view(k: String): Data? = synchronized(lock) { viewMap()[k] }
    private fun hiddenSet(k: String): MutableSet<String> =
        synchronized(lock) { hidden.getOrPut(k) { LinkedHashSet() } }

    @JvmStatic fun enabled(): Boolean = FishSettings.slayerProfitEnabled

    @JvmStatic
    fun init() {
        load()
        ItemsDb.initAsync()
        CroesusPrices.refreshIfStale()
        ClientTickEvents.END_CLIENT_TICK.register(ClientTickEvents.EndTick {
            try {
                tick(); flushSave(false)
            } catch (e: Exception) {
                FishDiag.fail("SlayerProfitTracker.3", "slayer profit tick failed (key=${curKey()})", e)
            }
        })
        FishEvents.worldChange.register { FishDiag.guard("SlayerProfitTracker.10", "flush on world change failed") { flushSave(true) }; false }
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents.CLIENT_STOPPING.register { FishDiag.guard("SlayerProfitTracker.11", "flush on client stop failed") { flushSave(true) } }
        FishEvents.chat.register { text ->
            if (enabled()) {
                try {
                    onChat(text.chatPlain.trim())
                } catch (e: Exception) {
                    FishDiag.fail("SlayerProfitTracker.4", "slayer profit chat handler failed", e)
                }
            }
            false
        }
    }

    private fun tick() {
        val now = System.currentTimeMillis()
        val prev = lastTickMs
        lastTickMs = now
        if (!enabled()) return

        if (now - lastPriceRefresh > 60_000L) { lastPriceRefresh = now; CroesusPrices.refreshIfStale() }
        if (resetArmedAt != 0L && now - resetArmedAt > RESET_CONFIRM_MS) resetArmedAt = 0L

        val k = curKey()
        if (k == null || !SlayerManager.isActiveSlayer() || !SlayerManager.onQuestIsland()) return
        val (t, s) = bothData(k)

        if (idlePaused) return

        if (lastActivityMs > 0 && now - lastActivityMs > idleMs()) {
            synchronized(lock) {
                t.activeMs = (t.activeMs - idleMs()).coerceAtLeast(0)
                s.activeMs = (s.activeMs - idleMs()).coerceAtLeast(0)
            }
            idlePaused = true
            save()
            return
        }
        if (prev > 0) {
            val delta = (now - prev).coerceIn(0, MAX_TICK_MS)
            if (delta > 0) synchronized(lock) { t.activeMs += delta; s.activeMs += delta }
        }
    }

    private fun noteActivity() {
        lastActivityMs = System.currentTimeMillis()
        idlePaused = false
    }

    fun onQuestStarted() { lastQuestStartMs = System.currentTimeMillis() }

    fun onBossKill(type: SlayerType) {
        val k = key(type, SlayerManager.tier)
        synchronized(lock) { val (t, s) = bothData(k); t.bosses++; s.bosses++ }
        fishmod.features.achievements.AchBus.post(fishmod.features.achievements.AchEvent.SlayerKill(type.name, SlayerManager.tier))
        noteActivity()
        save()
    }

    fun observePurse(purse: Double) {
        if (purse < 0) { lastPurse = -1.0; return }
        val prev = lastPurse
        lastPurse = purse
        if (!enabled() || prev < 0) return
        val k = curKey() ?: return
        if (!SlayerManager.isActiveSlayer() || !SlayerManager.onQuestIsland()) return

        val delta = (purse - prev).toLong()
        if (delta == 0L) return
        if (delta < 0) {
            val cost = -delta
            if (cost in 1..SPAWN_COST_CAP &&
                System.currentTimeMillis() - lastQuestStartMs <= QUEST_START_WINDOW_MS
            ) {
                synchronized(lock) { val (t, s) = bothData(k); t.spawnCost += cost; s.spawnCost += cost }
                noteActivity()
                save()
            }
        } else if (delta in 1 until MOB_COIN_CAP) {
            synchronized(lock) {
                val (t, s) = bothData(k)
                t.mobKillCoins += delta; t.mobKillCoinHits++
                s.mobKillCoins += delta; s.mobKillCoinHits++
            }
            noteActivity()
            save()
        }
    }

    private fun onChat(s: String) {
        val k = curKey() ?: return

        val bank = AUTO_SLAYER_BANK.matcher(s)
        if (bank.find()) {
            val c = parseShort(bank.group(1))
            if (c in 1..SPAWN_COST_CAP) {
                synchronized(lock) { val (t, se) = bothData(k); t.spawnCost += c; se.spawnCost += c }
                noteActivity()
                save()
            }
            return
        }

        if (!SlayerManager.isActiveSlayer() || !SlayerManager.onQuestIsland()) return

        val drop = DROP_LINE.matcher(s)
        if (drop.find()) {
            val count = drop.group(1)?.replace(",", "")?.toLongOrNull() ?: 1L
            FishDiag.check(drop.group(1) == null || drop.group(1).replace(",", "").toLongOrNull() != null, "SlayerProfitTracker.5") { "drop count not numeric in '$s'" }
            val name = LEADING_GLYPHS.replace(drop.group(2).trim(), "").trim()
            FishDiag.check(name.isNotEmpty(), "SlayerProfitTracker.6") { "drop line parsed to empty item name: '$s'" }
            addDrop(k, name, count)
            return
        }
        val sack = SACK_PICKUP.matcher(s)
        if (sack.matches()) {
            val n = FishDiag.notNull(sack.group(1).replace(",", "").toLongOrNull(), "SlayerProfitTracker.7") { "sack pickup count not numeric: '$s'" } ?: return
            val name = sack.group(2).trim()
            if (name.endsWith("Coins") || ItemsDb.idFor(name) != null) addDrop(k, name, n)
        }
    }

    private fun parseShort(s: String): Long {
        val t = s.lowercase().replace(",", "")
        val mult = when {
            t.endsWith("k") -> 1_000.0
            t.endsWith("m") -> 1_000_000.0
            t.endsWith("b") -> 1_000_000_000.0
            else -> 1.0
        }
        val body = if (mult == 1.0) t else t.dropLast(1)
        return ((FishDiag.notNull(body.toDoubleOrNull(), "SlayerProfitTracker.8") { "auto-slayer bank amount not numeric: '$s'" } ?: 0.0) * mult).toLong()
    }

    private fun addDrop(k: String, name: String, count: Long) {
        if (name.isEmpty() || count <= 0 || name == COINS_ROW) return
        if (!name.endsWith("Coins") && idFor(name) == null) fishmod.utils.debug.FishDebug.LOGGER.debug("[Slayer] unpriced drop: '{}'", name)
        synchronized(lock) {
            val (t, s) = bothData(k)
            t.drops[name] = (t.drops[name] ?: 0L) + count
            s.drops[name] = (s.drops[name] ?: 0L) + count
        }
        noteActivity()
        save()
    }

    @JvmStatic
    // set from the /fm Display dropdown (the HUD mode line was removed)
    fun setMode(v: String) {
        FishSettings.slayerProfitDisplayMode = v
        resetArmedAt = 0L
        displayCache = null
    }

    @JvmStatic fun modeLabel(): String = if (sessionMode()) "This Session" else "Total"

    private fun isHiddenKey(k: String, name: String): Boolean = synchronized(lock) { hiddenSet(k).contains(name) }

    fun toggleHidden(type: SlayerType, tier: Int, name: String) {
        val k = key(type, tier)
        synchronized(lock) {
            val h = hiddenSet(k)
            if (!h.remove(name)) h.add(name)
        }
        save()
    }

    fun resetArmed(): Boolean = resetArmedAt != 0L && System.currentTimeMillis() - resetArmedAt <= RESET_CONFIRM_MS

    @JvmStatic
    fun armOrConfirmReset() {
        if (resetArmed()) { resetArmedAt = 0L; reset() }
        else resetArmedAt = System.currentTimeMillis()
    }

    @JvmStatic
    fun reset() {
        val k = curKey()
        synchronized(lock) {
            if (k != null) viewMap().remove(k) else viewMap().clear()
        }
        idlePaused = false
        lastActivityMs = 0
        lastPurse = -1.0
        save()
    }

    class Row(
        @JvmField val name: String,
        @JvmField val count: Long,
        @JvmField val value: Double,
        @JvmField val priced: Boolean,
        @JvmField val coins: Boolean = false,
        @JvmField val id: String? = null,
    )

    private val RUNE_NAME = Regex("^(.+) Rune ([IVX]+)$")
    private val SHARD_NAME = Regex("^(.+) Shard$")

    // rune display name -> id part where they differ (NEU repo: ZOMBIE_SLAYER_RUNE = Pestilence Rune)
    private val RUNE_ALIAS = mapOf("PESTILENCE" to "ZOMBIE_SLAYER")
    private val RUNE_ID = Regex("^RUNE_(.+)_(\\d+)$")

    // try RUNE_X_N, then the NEU form X_RUNE;N
    private fun unitPrice(id: String): Double {
        val p = CroesusPrices.price(id)
        if (p > 0) return p
        val m = RUNE_ID.matchEntire(id) ?: return p
        return CroesusPrices.price("${m.groupValues[1]}_RUNE;${m.groupValues[2]}")
    }

    private val NON_ID = Regex("[^A-Z0-9]+")
    private fun idPart(s: String) = s.uppercase().replace("'", "").replace(NON_ID, "_").trim('_')

    private fun idFor(name: String): String? {
        if (name.endsWith("Coins")) return null
        ItemsDb.idFor(name)?.let { return it }
        RUNE_NAME.matchEntire(name)?.let { m ->
            val lvl = fishmod.utils.data.Roman.toInt(m.groupValues[2])
            if (lvl > 0) return "RUNE_${idPart(m.groupValues[1]).let { RUNE_ALIAS[it] ?: it }}_$lvl"
        }
        SHARD_NAME.matchEntire(name)?.let { return fishmod.features.hunting.ShardTracker.id(it.groupValues[1]) }
        return fishmod.features.ProfitTrackerKit.bookId(name)
    }

    fun rows(type: SlayerType, tier: Int): List<Row> {
        val k = key(type, tier)
        val d = view(k)
        val snap = synchronized(lock) { if (d != null) LinkedHashMap(d.drops) else LinkedHashMap() }
        val out = ArrayList<Row>(snap.size + 1)
        for ((name, count) in snap) {
            val id = idFor(name)
            val unit = if (id != null) unitPrice(id) else 0.0
            if (unit.isNaN()) FishDiag.fail("SlayerProfitTracker.12", "price NaN for slayer drop $name ($id)")
            out.add(Row(name, count, unit * count, id != null && unit > 0, id = id))
        }
        if (countKillCoins()) {
            val mkc = d?.mobKillCoins ?: 0L
            if (mkc > 0) out.add(Row(COINS_ROW, d?.mobKillCoinHits ?: 0L, mkc.toDouble(), priced = true, coins = true))
        }
        out.sortByDescending { it.value }
        return out
    }

    fun totalDrops(): Map<String, Long> = synchronized(lock) {
        val m = HashMap<String, Long>(); for (d in total.values) for ((n, c) in d.drops) m[n] = (m[n] ?: 0L) + c; m
    }

    fun recentlyActive(): Boolean = lastActivityMs > 0 && System.currentTimeMillis() - lastActivityMs <= idleMs()

    fun partyLine(total: Boolean): String? {
        if (!enabled()) return null
        val ms = synchronized(lock) { (if (total) this.total else session).values.sumOf { it.activeMs } }
        return fishmod.features.ProfitTrackerKit.partyLine("Slayer", total, allProfit(!total), ms)
    }

    fun allProfit(sessionOnly: Boolean): Double {
        val snap = synchronized(lock) { (if (sessionOnly) session else total).values.map { Triple(HashMap(it.drops), it.spawnCost, it.mobKillCoins) } }
        return snap.sumOf { (drops, cost, mkc) ->
            drops.entries.sumOf { (n, c) -> (idFor(n)?.let { unitPrice(it) } ?: 0.0) * c } + mkc - cost
        }
    }

    fun spawnCost(type: SlayerType, tier: Int): Long = view(key(type, tier))?.spawnCost ?: 0L
    fun bosses(type: SlayerType, tier: Int): Int = view(key(type, tier))?.bosses ?: 0
    fun activeMs(type: SlayerType, tier: Int): Long = view(key(type, tier))?.activeMs ?: 0L
    fun isPaused(): Boolean = idlePaused

    fun profit(type: SlayerType, tier: Int): Double = profit(type, tier, rows(type, tier))

    private fun profit(type: SlayerType, tier: Int, rows: List<Row>): Double {
        val k = key(type, tier)
        val gained = rows.filter { !isHiddenKey(k, it.name) }.sumOf { it.value }
        return gained - spawnCost(type, tier).toDouble()
    }

    fun profitPerHour(type: SlayerType, tier: Int): Double = profitPerHour(type, tier, profit(type, tier))

    private fun profitPerHour(type: SlayerType, tier: Int, profit: Double): Double {
        val ms = activeMs(type, tier)
        if (ms < 5_000L) return 0.0
        return profit * 3_600_000.0 / ms
    }

    fun hasData(type: SlayerType, tier: Int): Boolean {
        val d = view(key(type, tier)) ?: return false
        return synchronized(lock) { d.bosses > 0 || d.drops.isNotEmpty() || d.spawnCost > 0 || d.mobKillCoins > 0 }
    }

    class DisplayRow(@JvmField val label: String, @JvmField val value: String, @JvmField val tag: String)

    private fun sh(v: Double): String = SlayerStatsTracker.short(v)
    private fun sep(v: Long): String = String.format("%,d", v)

    private var scroll = 0
    fun scrollBy(d: Int) { scroll = (scroll + d).coerceAtLeast(0); displayCacheAt = 0L }
    private var displayCache: List<DisplayRow>? = null
    private var displayCacheKey: String? = null
    private var displayCacheAt = 0L

    fun display(type: SlayerType, tier: Int, interactive: Boolean): List<DisplayRow> {
        if (interactive) return buildDisplay(type, tier, true)
        val now = System.currentTimeMillis()
        val k = key(type, tier)
        val cached = displayCache
        if (cached != null && displayCacheKey == k && now - displayCacheAt < 1000L) return cached
        return buildDisplay(type, tier, false).also {
            displayCache = it
            displayCacheKey = k
            displayCacheAt = now
        }
    }

    private val EX_ROWS = listOf(
        Row("Foul Flesh", 214, 5_350_000.0, true, id = "FOUL_FLESH"),
        Row("Revenant Flesh", 96, 1_200_000.0, true, id = "REVENANT_FLESH"),
        Row("Mob Kill Coins", 140, 640_000.0, true, true),
        Row("Revenant Catalyst", 3, 45_000.0, true, id = "REVENANT_CATALYST"),
        Row("Scythe Blade", 1, 0.0, false),
    )
    private const val EX_HIDDEN = "Revenant Catalyst"

    fun exampleDisplay(type: SlayerType, tier: Int): List<DisplayRow> = buildDisplay(type, tier, false, true)

    private fun buildDisplay(type: SlayerType, tier: Int, interactive: Boolean, example: Boolean = false): List<DisplayRow> {
        val k = key(type, tier)
        val out = ArrayList<DisplayRow>(24)
        val allRows = if (example) EX_ROWS.filter { !it.coins || countKillCoins() } else rows(type, tier)
        val exBosses = 38L
        val exCost = 1_900_000.0
        val exMs = 5_400_000L
        fun isHid(name: String) = if (example) name == EX_HIDDEN else isHiddenKey(k, name)

        val cat = "${type.displayName} $tier"
        out.add(
            if (!example && resetArmed()) DisplayRow("§c§lClick again to reset ${modeLabel()}!", "", "title")
            else DisplayRow("§e§l$cat Profit §7(${modeLabel()})" + (if (!example && isPaused()) " §8(idle)" else ""), "", "title")
        )

        val cap = FishSettings.slayerProfitLines.coerceIn(3, 30)
        val minVal = FishSettings.slayerProfitMinValue.coerceAtLeast(0).toDouble()
        val revealHidden = interactive || FishSettings.slayerProfitShowHidden

        // rows under the min value collapse into one line; the rest scroll (same behaviour as the other profit trackers)
        var collapsedValue = 0.0
        var collapsedCount = 0
        val shownRows = ArrayList<Row>()
        for (r in allRows) {
            val hiddenRow = isHid(r.name)
            if (hiddenRow && !revealHidden) continue
            if (!hiddenRow && minVal > 0 && r.value < minVal && !r.coins) {
                collapsedValue += r.value
                collapsedCount++
                continue
            }
            shownRows.add(r)
        }
        val live = !example
        val maxScroll = (shownRows.size - cap).coerceAtLeast(0)
        val from = if (live) scroll.coerceIn(0, maxScroll).also { scroll = it } else 0
        if (from > 0) out.add(DisplayRow("§8  ▲ $from more", "", "up"))
        for (r in shownRows.drop(from).take(cap)) {
            val hiddenRow = isHid(r.name)
            val label = when {
                hiddenRow -> "§7| §8§m${r.name} ${sep(r.count)}"
                r.coins -> "§7| §6Mob Kill Coins"
                else -> "§7| ${fishmod.features.ProfitTrackerKit.rarityColor(r.id) ?: "§f"}${r.name} §f${sep(r.count)}"
            }
            val value = when {
                hiddenRow -> "§8§m${sh(r.value)}"
                r.priced -> "§6${sh(r.value)}"
                else -> "§8?"
            }
            out.add(DisplayRow(label, value, if (r.coins) "coins" else "item:${r.name}"))
        }
        val below = shownRows.size - from - cap
        if (below > 0) out.add(DisplayRow("§8  ▼ $below more §7(scroll in inventory)", "", "down"))
        if (collapsedCount > 0) {
            val noun = if (collapsedCount == 1) "item" else "items"
            out.add(DisplayRow("§7| §8$collapsedCount more $noun", "§6${sh(collapsedValue)}", "collapsed"))
        }

        val ms = if (example) exMs else activeMs(type, tier)
        val cost = if (example) exCost else spawnCost(type, tier).toDouble()
        out.add(DisplayRow("§7Bosses §f${sep(if (example) exBosses else bosses(type, tier).toLong())}", "", "bosses"))
        out.add(DisplayRow("§7Spawn Costs §c-${sh(cost)}", "", "cost"))
        out.add(DisplayRow("§7Playtime §f${fishmod.features.diana.DianaTracker.fmtTime(ms)}", "", "time"))

        val p = if (example) allRows.filter { !isHid(it.name) }.sumOf { it.value } - cost else profit(type, tier, allRows)
        val pph = if (example) p * 3_600_000.0 / ms else profitPerHour(type, tier, p)
        val pc = if (p < 0) "§c" else "§6"
        val rc = if (pph < 0) "§c" else "§7"
        out.add(DisplayRow("§eProfit $pc${sh(p)} §7($rc${sh(pph)}§7/h)", "", "profit"))

        return out
    }

    private class Persisted {
        var total: MutableMap<String, Data>? = null
        var hidden: MutableMap<String, MutableList<String>>? = null
    }

    private fun load() {
        synchronized(lock) {
            val file = File(FILE_PATH)
            if (!file.exists()) return
            try {
                val root = JsonParser.parseString(file.readText())
                if (root is JsonObject && root.has("total")) {
                    val p: Persisted? = GSON.fromJson(root, Persisted::class.java)
                    total = p?.total ?: HashMap()
                    hidden = HashMap()
                    p?.hidden?.forEach { (kk, v) -> hidden[kk] = LinkedHashSet(v) }
                } else {
                    val t: Type = object : TypeToken<MutableMap<String, Data>>() {}.type
                    total = GSON.fromJson(root, t) ?: HashMap()
                }
            } catch (e: Exception) {
                FishDiag.fail("SlayerProfitTracker.1", "failed to load $FILE_PATH, quarantining", e)
                fishmod.utils.SafeFiles.quarantine(file, e)
            }
        }
    }

    private var saveDirty = false
    private var lastSaveMs = 0L

    private fun save() {
        saveDirty = true
        displayCache = null
    }

    private fun flushSave(force: Boolean) {
        if (!saveDirty) return
        val now = System.currentTimeMillis()
        if (!force && now - lastSaveMs < 30_000L) return
        saveDirty = false
        lastSaveMs = now
        saveNow()
    }

    private fun saveNow() {
        val json = try { synchronized(lock) {
            val p = Persisted()
            p.total = total
            val h = HashMap<String, MutableList<String>>()
            hidden.forEach { (kk, v) -> h[kk] = ArrayList(v) }
            p.hidden = h
            GSON.toJson(p)
        } } catch (e: Exception) {
            FishDiag.fail("SlayerProfitTracker.9", "failed to serialise slayer profit data (${total.size} keys)", e)
            return
        }
        writeExecutor.execute {
            try {
                fishmod.utils.SafeFiles.writeAtomic(File(FILE_PATH), json)
            } catch (e: Exception) {
                FishDiag.fail("SlayerProfitTracker.2", "failed to write $FILE_PATH", e)
            }
        }
    }
}
