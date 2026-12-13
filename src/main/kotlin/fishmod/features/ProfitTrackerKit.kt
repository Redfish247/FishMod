package fishmod.features

import com.mojang.brigadier.arguments.StringArgumentType
import fishmod.compat.curScreen
import fishmod.utils.FishMsg
import fishmod.utils.networth.ItemsDb
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback
import net.fabricmc.fabric.api.client.command.v2.ClientCommands

object ProfitTrackerKit {

    interface Cat { val color: String; val short: String }

    private val EDIT_ARGS = Regex("""^(.+?)\s+(-?[\d,]+(?:\.\d+)?[kmb]?)$""", RegexOption.IGNORE_CASE)

    private fun parseAmount(s: String): Long? {
        val t = s.lowercase().replace(",", "")
        val mult = when { t.endsWith("k") -> 1_000.0; t.endsWith("m") -> 1_000_000.0; t.endsWith("b") -> 1_000_000_000.0; else -> 1.0 }
        return t.removeSuffix("k").removeSuffix("m").removeSuffix("b").toDoubleOrNull()?.let { (it * mult).toLong() }
    }

    fun <C> registerEdit(literal: String, label: String, defaultCat: C, cats: Array<C>, existing: () -> Collection<String>, edit: (C, String, Long) -> Unit)
        where C : Enum<C>, C : Cat {
        fun known(): Map<String, C> {
            val m = LinkedHashMap<String, C>()
            for (k in existing()) {
                val cat = cats.firstOrNull { k.startsWith(it.name + "|") } ?: continue
                m.putIfAbsent(k.substringAfter('|'), cat)
            }
            return m
        }
        ClientCommandRegistrationCallback.EVENT.register { d, _ ->
            d.register(ClientCommands.literal(literal).then(ClientCommands.literal("edit").then(
                ClientCommands.argument("args", StringArgumentType.greedyString())
                    .suggests { _, b ->
                        val rem = b.remaining
                        if (!EDIT_ARGS.matches(rem)) {
                            val low = rem.lowercase()
                            val names = LinkedHashSet<String>(known().keys)
                            if (low.length >= 2) names.addAll(ItemsDb.names())
                            names.filter { it.lowercase().startsWith(low) }.sorted().take(60).forEach { b.suggest(it) }
                        }
                        b.buildFuture()
                    }
                    .executes { ctx ->
                        val raw = StringArgumentType.getString(ctx, "args").trim()
                        val m = EDIT_ARGS.matchEntire(raw)
                        val n = m?.let { parseAmount(it.groupValues[2]) }
                        if (m == null || n == null || n == 0L) {
                            FishMsg.send("§cUsage: /$literal edit <item> <number> (negative removes)"); return@executes 0
                        }
                        val typed = m.groupValues[1].trim()
                        val kn = known()
                        val hit = kn.entries.firstOrNull { it.key.equals(typed, true) }
                        val name = hit?.key ?: ItemsDb.names().firstOrNull { it.equals(typed, true) }
                        if (name == null) { FishMsg.send("§cUnknown item '$typed'."); return@executes 0 }
                        edit(hit?.value ?: defaultCat, name, n)
                        FishMsg.send("§a" + (if (n > 0) "Added " else "Removed ") + "§f" + Math.abs(n) + "x $name §a" + (if (n > 0) "to" else "from") + " the $label tracker.")
                        1
                    }
            )))
        }
    }

    class Row<C>(val cat: C, val name: String, val n: Long, val value: Double, val split: Map<C, Long> = emptyMap())

    private val RARITY = mapOf(
        "COMMON" to "§f", "UNCOMMON" to "§a", "RARE" to "§9", "EPIC" to "§5", "LEGENDARY" to "§6",
        "MYTHIC" to "§d", "DIVINE" to "§b", "SPECIAL" to "§c", "VERY_SPECIAL" to "§c",
    )

    fun rarityColor(id: String?): String? {
        id ?: return null
        val tier = ItemsDb.get(id)?.get("tier")?.asString
            ?: fishmod.pv.data.AttributeShardsData.all().firstOrNull { it.priceId() == id }?.rarity
            ?: neuRarity(id)
        return RARITY[tier ?: "COMMON"]
    }

    private val NEU_BOOK = Regex("^ENCHANTMENT_(.+)_(\\d+)$")
    private val NEU_RUNE = Regex("^RUNE_(.+)_(\\d+)$")
    private val RARITY_LINE = Regex("^(VERY SPECIAL|UNCOMMON|COMMON|RARE|EPIC|LEGENDARY|MYTHIC|DIVINE|SPECIAL)\\b")

    private fun neuRarity(id: String): String? {
        val neuId = NEU_BOOK.matchEntire(id)?.let { "${it.groupValues[1]};${it.groupValues[2]}" }
            ?: NEU_RUNE.matchEntire(id)?.let { "${it.groupValues[1]}_RUNE;${it.groupValues[2]}" } ?: id
        val lore = fishmod.pv.neu.NeuRepoCache.get(neuId)?.getAsJsonArray("lore") ?: return null
        return lore.reversed().firstNotNullOfOrNull { RARITY_LINE.find(fishmod.utils.TextStrip.plain(it.asString).trim())?.value?.replace(' ', '_') }
    }

    private val BOOK = Regex("""^(?:Enchanted Book \()?(.+?) (\d+|[IVXL]+)\)?(?: Book)?$""")
    private val ROMAN = mapOf("I" to 1, "II" to 2, "III" to 3, "IV" to 4, "V" to 5, "VI" to 6, "VII" to 7, "VIII" to 8, "IX" to 9, "X" to 10)

    fun bookId(name: String): String? {
        val m = BOOK.find(name.trim()) ?: return null
        val lvl = m.groupValues[2].toIntOrNull() ?: ROMAN[m.groupValues[2]] ?: return null
        val base = m.groupValues[1].uppercase().replace(' ', '_')
        return listOf("ENCHANTMENT_${base}_$lvl", "ENCHANTMENT_ULTIMATE_${base}_$lvl").firstOrNull { fishmod.features.dungeon.trackers.CroesusPrices.cachedPrice(it) > 0 }
    }

    fun <C> mergeSources(rows: List<Row<C>>): List<Row<C>> where C : Enum<C>, C : Cat = rows.groupBy { it.name }.map { (name, rs) ->
        if (rs.size == 1) rs[0]
        else Row(rs.maxBy { it.n }.cat, name, rs.sumOf { it.n }, rs.sumOf { it.value }, rs.sortedBy { it.cat.ordinal }.associate { it.cat to it.n })
    }

    fun <C> sort(rows: List<Row<C>>, mode: String): List<Row<C>> where C : Enum<C>, C : Cat = when (mode) {
        "Least Profit" -> rows.sortedBy { it.value }
        "Category" -> rows.sortedWith(compareBy<Row<C>> { it.cat.ordinal }.thenByDescending { it.value })
        else -> rows.sortedByDescending { it.value }
    }

    fun <C> rowLine(r: Row<C>, value: String, nameColor: String?, showSources: Boolean): String where C : Enum<C>, C : Cat =
        "$value	§7| ${nameColor ?: r.cat.color}${r.name} §f${"%,d".format(r.n)}" +
            (if (r.split.isEmpty() || !showSources) "" else " §8(" + r.split.entries.joinToString(" ") { "${it.key.color}${it.key.short} §f${"%,d".format(it.value)}" } + "§8)")

    private var sackScreenMs = 0L

    init {
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.END_CLIENT_TICK.register { if (sackTitle()) sackScreenMs = System.currentTimeMillis() }
    }

    private fun sackTitle(): Boolean {
        val t = net.minecraft.client.Minecraft.getInstance().curScreen?.title?.string ?: return false
        return t.contains("Sack", ignoreCase = true)
    }

    fun sackScreenOpen(): Boolean = sackTitle() || System.currentTimeMillis() - sackScreenMs < 35_000

    fun inSacks(id: String?, vararg sacks: String): Boolean {
        id ?: return false
        val defs = fishmod.pv.neu.NeuRepoCache.sackDefinitions()
        if (defs.isEmpty()) return true
        val want = id.replace(':', '-')
        return sacks.any { s -> defs[s]?.any { it.replace(':', '-') == want } == true }
    }

    private val FISHING_SACKS = arrayOf("Fishing", "Enchanted Fishing", "Lava Fishing", "Bait", "Bronze Trophy Fishing", "Silver Trophy Fishing")

    fun isFishingLeak(id: String?, now: Long, ownActivityMs: Long): Boolean {
        if (!fishmod.features.fishing.FishingTrackerStore.castRecent(now)) return false
        if (now - ownActivityMs < 5_000L) return false
        val defs = fishmod.pv.neu.NeuRepoCache.sackDefinitions()
        return defs.isEmpty() || inSacks(id, *FISHING_SACKS)
    }

    fun perHour(v: Double, timeMs: Long) = if (timeMs < 60_000) 0.0 else v * 3_600_000.0 / timeMs

    fun partyLine(name: String, total: Boolean, profit: Double, ms: Long): String {
        val ph = if (ms >= 60_000) " (${fishmod.features.diana.DianaTracker.short(perHour(profit, ms))}/h)" else ""
        return "$name Profit (${if (total) "Total" else "Session"}): ${fishmod.features.diana.DianaTracker.short(profit)}$ph"
    }

    private fun dungeonLine(): String {
        val v = fishmod.features.party.PartyLootScreen.totalValueForChat()
        val runs = fishmod.features.party.PartyLootScreen.runsForChat()
        val sh = fishmod.features.diana.DianaTracker.short(v)
        return "Dungeon Profit: $sh | $runs runs (${fishmod.features.diana.DianaTracker.short(v / maxOf(1, runs))}/run)"
    }

    @JvmStatic
    fun partyReply(arg: String?): String? {
        val total = "total".equals(arg, true)
        fun at(l: fishmod.utils.SkyblockLocation) = fishmod.utils.SkyblockLocation.`in`(l)
        return (if (fishmod.features.kuudra.Kuudra.inKuudra()) fishmod.features.kuudra.KuudraLoot.partyLine(total) else null)
            ?: (if (fishmod.utils.config.values.FishSettings.pcDprofit && (at(fishmod.utils.SkyblockLocation.DUNGEON) || at(fishmod.utils.SkyblockLocation.DUNGEON_HUB))) dungeonLine() else null)
            ?: (if (fishmod.features.garden.Garden.inGarden()) fishmod.features.garden.FarmingProfitTracker.partyLine(total) else null)
            ?: (if (fishmod.features.mining.Mining.inMiningIsland()) fishmod.features.mining.MiningProfitTracker.partyLine(total) else null)
            ?: (if (fishmod.features.slayer.SlayerProfitTracker.recentlyActive()) fishmod.features.slayer.SlayerProfitTracker.partyLine(total) else null)
            ?: (if (fishmod.features.fishing.FishingTrackerStore.castRecent(System.currentTimeMillis())) fishmod.features.fishing.FishingTrackers.partyLine(total) else null)
            ?: (if (at(fishmod.utils.SkyblockLocation.THE_END)) fishmod.features.end.DragonProfitTracker.partyLine() else null)
            ?: (if (at(fishmod.utils.SkyblockLocation.PRIVATE_ISLAND)) fishmod.features.general.ExperimentProfitTracker.partyLine() else null)
            ?: (if (at(fishmod.utils.SkyblockLocation.CRIMSON_ISLE)) fishmod.features.kuudra.KuudraLoot.partyLine(total) else null)
    }

    class LineCache {
        private var ver = -1; private var at = 0L; private var lines: List<String> = emptyList()
        fun get(version: Int, build: () -> List<String>): List<String> {
            val now = System.currentTimeMillis()
            if (ver == version && now - at < 1000) return lines
            ver = version; at = now
            lines = build()
            return lines
        }
    }
}
