package fishmod.features.end

import fishmod.compat.curScreen
import fishmod.features.ProfitTrackerKit
import fishmod.features.dungeon.trackers.CroesusPrices
import fishmod.features.mining.MiningHuds
import fishmod.features.slayer.EndAlertSettings as S
import fishmod.utils.SkyblockLocation
import fishmod.utils.TextStrip
import fishmod.features.hud.ItemValue
import fishmod.features.hud.fishmodCustomDataTag
import fishmod.utils.debug.FishDebug
import fishmod.utils.debug.FishDiag
import fishmod.utils.events.FishEvents
import fishmod.utils.events.chatPlain
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents
import net.minecraft.client.Minecraft

object DragonProfitTracker {

    private val SPAWN = Regex("^☬ The (\\w+) Dragon has spawned!$")
    private val DOWN = Regex("^(\\w+) DRAGON DOWN!$")
    private val ESSENCE = Regex("^\\+(\\d+) Dragon Essence$")
    // from SkyHanni (DragonFeatures eyePlacedPattern / eyeRemovedPattern)
    private const val EYE_PLACED = "☬ You placed a Summoning Eye!"
    private const val EYE_RECOVERED = "You recovered a Summoning Eye!"
    private const val LOOT_WINDOW_MS = 60_000L

    private class Loot(val name: String, var count: Long, var unit: Double = 0.0)

    private val kills = LinkedHashMap<String, Int>()
    private val loot = LinkedHashMap<String, Loot>()
    private var eyesPlaced = 0
    private var pendingEyes = 0
    private var lootUntil = 0L
    private var lastInv: Map<String, Int>? = null
    private var tick = 0
    private var activeMs = 0L
    private var lastGainMs = 0L

    fun reset() { kills.clear(); loot.clear(); eyesPlaced = 0; pendingEyes = 0; lootUntil = 0L; lastInv = null; activeMs = 0L; lastGainMs = 0L }

    // active time between dragon events, gaps capped so AFK doesn't count
    private fun active() {
        val now = System.currentTimeMillis()
        if (lastGainMs != 0L) activeMs += minOf(now - lastGainMs, 300_000L)
        lastGainMs = now
    }

    private fun inEnd() = SkyblockLocation.`in`(SkyblockLocation.THE_END)

    fun init() {
        FishEvents.chat.register { text ->
            if (S.dragonTracker && inEnd()) FishDiag.guard("DragonProfitTracker.1", "dragon tracker chat failed") { onChat(TextStrip.plain(text.chatPlain).trim()) }
            false
        }
        FishEvents.worldChange.register { pendingEyes = 0; lootUntil = 0L; lastInv = null; false }
        ClientTickEvents.END_CLIENT_TICK.register { mc ->
            if (S.dragonTracker && ++tick % 10 == 0 && System.currentTimeMillis() < lootUntil) {
                FishDiag.guard("DragonProfitTracker.2", "dragon loot scan failed") { scanInventory(mc) }
            }
        }
        MiningHuds.reg("Dragon Profit", "end_dragon_profit", 170, 80,
            { S.dragonTrackerX }, { S.dragonTrackerX = it }, { S.dragonTrackerY }, { S.dragonTrackerY = it },
            { S.dragonTrackerScale }, { S.dragonTrackerScale = it },
            { S.dragonTracker && inEnd() }, { S.dragonTracker },
            example = { listOf("§5§lDragon Profit", "§61.1M §7(1.6M/h)\t§7| §5Young Dragon Fragment §f12", "§640k §7(60k/h)\t§7| §dDragon Essence §f20",
                "§7Kills §f4 §8(Young 2, Wise 1, Old 1)", "§7Summoning Eyes §f3 §7(§c-3.3M§7)", "§7Playtime §f40m 0s", "§eProfit §c-2.1M §7(§c-3.2M§7/h)") },
            lines = ::lines)
    }

    private fun onChat(s: String) {
        when {
            s.startsWith(EYE_PLACED) -> pendingEyes++
            s == EYE_RECOVERED -> if (pendingEyes > 0) pendingEyes--
            else -> {
                SPAWN.matchEntire(s)?.let { eyesPlaced += pendingEyes; pendingEyes = 0; active(); return }
                DOWN.matchEntire(s)?.let { m ->
                    val type = m.groupValues[1].lowercase().replaceFirstChar { it.uppercase() }
                    kills.merge(type, 1, Int::plus)
                    active()
                    lootUntil = System.currentTimeMillis() + LOOT_WINDOW_MS
                    lastInv = Minecraft.getInstance().player?.let { inventoryCounts(it) }
                    return
                }
                ESSENCE.matchEntire(s)?.let { m -> if (System.currentTimeMillis() < lootUntil) add("ESSENCE_DRAGON", "Dragon Essence", m.groupValues[1].toLong()) }
            }
        }
    }

    private fun keyOf(st: net.minecraft.world.item.ItemStack): String? {
        val id = ItemValue.priceId(st) ?: return null
        if (id != "PET") return id
        val raw = st.fishmodCustomDataTag()?.getString("petInfo")?.orElse("") ?: return id
        val o = try { com.google.gson.JsonParser.parseString(raw).asJsonObject } catch (e: Exception) { return id }
        return "PET_" + o.get("type")?.asString + "_" + o.get("tier")?.asString
    }

    private fun inventoryCounts(p: net.minecraft.world.entity.player.Player): Map<String, Int> {
        val m = HashMap<String, Int>()
        for (i in 0 until 36) {
            val st = p.inventory.getItem(i)
            if (st.isEmpty) continue
            val id = keyOf(st) ?: continue
            m.merge(id, st.count, Int::plus)
        }
        return m
    }

    private fun scanInventory(mc: Minecraft) {
        val p = mc.player ?: return
        val now = inventoryCounts(p)
        val before = lastInv
        lastInv = now
        if (before == null || mc.curScreen != null) return
        for ((id, n) in now) {
            val d = n - (before[id] ?: 0)
            if (d <= 0) continue
            val st = (0 until 36).map { p.inventory.getItem(it) }.firstOrNull { !it.isEmpty && keyOf(it) == id } ?: continue
            val unit = if (id.startsWith("PET_")) ItemValue.estimate(st) else 0.0
            if (unit == 0.0 && id.startsWith("PET_")) FishDebug.LOGGER.debug("Dragon pet unpriced: {}", id)
            add(id, st.hoverName.string, d.toLong(), unit)
        }
    }

    private fun add(id: String, name: String, n: Long, unit: Double = 0.0) {
        val l = loot.getOrPut(id) { Loot(name, 0) }
        l.count += n
        if (unit > 0) l.unit = unit
    }

    private fun sh(v: Double): String = fishmod.features.diana.DianaTracker.short(v)

    fun partyLine(): String? {
        if (!S.dragonTracker) return null
        val p = loot.entries.sumOf { (id, l) -> (if (l.unit > 0) l.unit else CroesusPrices.price(id)) * l.count } - eyesPlaced * CroesusPrices.price("SUMMONING_EYE")
        return ProfitTrackerKit.partyLine("Dragon", false, p, activeMs) + " | ${kills.values.sum()} dragons"
    }

    private fun lines(): List<String> {
        val total = kills.values.sum()
        if (total == 0 && eyesPlaced == 0 && loot.isEmpty()) return listOf("§5§lDragon Profit", "§7No dragons yet")
        val eyeCost = eyesPlaced * CroesusPrices.price("SUMMONING_EYE")
        val rows = loot.entries.map { (id, l) -> Triple(l, id, (if (l.unit > 0) l.unit else CroesusPrices.price(id)) * l.count) }.sortedByDescending { it.third }
        val profit = rows.sumOf { it.third } - eyeCost
        val out = ArrayList<String>()
        out.add("§5§lDragon Profit")
        for ((l, id, v) in rows.take(8)) {
            val value = if (v > 0) "§6${sh(v)}" + (if (activeMs < 60_000) "" else " §7(${sh(rate(v))}/h)") else ""
            out.add(value + "\t§7| " + (ProfitTrackerKit.rarityColor(id) ?: "§f") + TextStrip.plain(l.name) + " §f" + "%,d".format(l.count))
        }
        out.add("§7Kills §f$total" + if (kills.isEmpty()) "" else " §8(" + kills.entries.joinToString(", ") { "${it.key} ${it.value}" } + ")")
        out.add("§7Summoning Eyes §f$eyesPlaced" + if (eyeCost > 0) " §7(§c-${sh(eyeCost)}§7)" else "")
        out.add("§7Playtime §f" + fishmod.features.diana.DianaTracker.fmtTime(activeMs))
        val pc = if (profit < 0) "§c" else "§6"
        out.add("§eProfit $pc${sh(profit)} §7($pc${sh(rate(profit))}§7/h)")
        return out
    }

    private fun rate(v: Double) = ProfitTrackerKit.perHour(v, activeMs)
}
