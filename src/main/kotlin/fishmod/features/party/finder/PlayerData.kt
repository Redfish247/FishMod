package fishmod.features.party.finder

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import fishmod.features.achievements.AchApiSync
import fishmod.pv.networth.InventoryDecoder
import fishmod.utils.HypixelApi
import fishmod.utils.debug.FishDiag
import net.minecraft.client.Minecraft

object PlayerData {
    private const val TTL_MS = 5 * 60_000L
    private const val FAIL_TTL_MS = 30_000L

    private val SLAYER_KEYS = mapOf(
        "Revenant" to "zombie", "Tarantula" to "spider", "Sven" to "wolf",
        "Voidgloom" to "enderman", "Inferno" to "blaze", "Riftstalker" to "vampire",
    )
    private val SLAYER_XP = mapOf(
        "zombie" to longArrayOf(5, 15, 200, 1_000, 5_000, 20_000, 100_000, 400_000, 1_000_000),
        "spider" to longArrayOf(5, 25, 200, 1_000, 5_000, 20_000, 100_000, 400_000, 1_000_000),
        "wolf" to longArrayOf(10, 30, 250, 1_500, 5_000, 20_000, 100_000, 400_000, 1_000_000),
        "enderman" to longArrayOf(10, 30, 250, 1_500, 5_000, 20_000, 100_000, 400_000, 1_000_000),
        "blaze" to longArrayOf(10, 30, 250, 1_500, 5_000, 20_000, 100_000, 400_000, 1_000_000),
        "vampire" to longArrayOf(20, 75, 240, 840, 2_400),
    )

    private class Entry(val at: Long, val facts: FinderFacts?)
    private val cache = HashMap<String, Entry>()
    private val waiting = HashMap<String, MutableList<(FinderFacts?) -> Unit>>()

    private fun fresh(e: Entry?): Boolean =
        e != null && System.currentTimeMillis() - e.at < (if (e.facts == null) FAIL_TTL_MS else TTL_MS)

    fun cached(name: String): FinderFacts? = cache[name.lowercase()]?.takeIf(::fresh)?.facts

    fun isLoading(name: String): Boolean = waiting.containsKey(name.lowercase())

    fun known(name: String): Boolean = fresh(cache[name.lowercase()])

    fun get(name: String, cb: (FinderFacts?) -> Unit) {
        val key = name.lowercase()
        cache[key]?.takeIf(::fresh)?.let { cb(it.facts); return }
        waiting[key]?.let { it.add(cb); return }
        waiting[key] = mutableListOf(cb)
        HypixelApi.getMemberByName(name) { member ->
            val facts = member?.let { m ->
                try { build(m) } catch (t: Throwable) { FishDiag.fail("PlayerData.1", "finder facts build failed for $name", t); null }
            }
            Minecraft.getInstance().execute {
                if (cache.size >= 200) cache.entries.removeIf { !fresh(it.value) }
                if (cache.size >= 200) cache.clear()
                cache[key] = Entry(System.currentTimeMillis(), facts)
                waiting.remove(key)?.forEach { it(facts) }
            }
        }
    }

    fun clear() { cache.clear() }

    private fun path(o: JsonObject?, p: String): JsonElement? {
        var cur: JsonElement = o ?: return null
        for (k in p.split('.')) cur = (if (cur.isJsonObject) cur.asJsonObject.get(k) else null) ?: return null
        return cur
    }

    private fun num(o: JsonObject?, p: String): Double =
        path(o, p)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asDouble ?: 0.0

    fun build(m: JsonObject): FinderFacts {
        val stats = HashMap(AchApiSync.stats(m))
        stats["mp"] = maxOf(num(m, "accessory_bag_storage.highest_magical_power"), num(m, "accessory_bag_storage.magical_power"))
        stats["sb.level"] = Math.floor(num(m, "leveling.experience") / 100.0)
        stats["fish.trophy"] = num(m, "trophy_fish.total_caught")
        for ((mode, key) in SLAYER_KEYS) {
            val xp = num(m, "slayer.slayer_bosses.$key.xp")
            stats["slayer.level.$mode"] = (SLAYER_XP[key] ?: continue).count { xp >= it }.toDouble()
        }

        val sPlus = HashMap<String, Int>()
        val s = HashMap<String, Int>()
        for ((type, prefix) in listOf("catacombs" to "F", "master_catacombs" to "M")) {
            for (n in 1..7) {
                num(m, "dungeons.dungeon_types.$type.fastest_time_s_plus.$n").takeIf { it > 0 }?.let { sPlus["$prefix$n"] = (it / 1000).toInt() }
                num(m, "dungeons.dungeon_types.$type.fastest_time_s.$n").takeIf { it > 0 }?.let { s["$prefix$n"] = (it / 1000).toInt() }
            }
        }

        val stacks = if (InventoryDecoder.hasInventoryApi(m)) InventoryDecoder.parseCategories(m, null).values.flatten() else null
        val items = stacks?.mapTo(HashSet()) { it.id }
        val stars = HashMap<String, Int>()
        stacks?.forEach { st ->
            val n = maxOf(st.extraAttributes.getIntOr("upgrade_level", 0), st.extraAttributes.getIntOr("dungeon_item_level", 0))
            if (n > (stars[st.id] ?: 0)) stars[st.id] = n
        }

        val rarities = FinderRegistry.data.rarities
        var griffin = -1
        path(m, "pets_data.pets")?.takeIf { it.isJsonArray }?.asJsonArray?.forEach { p ->
            val o = p.takeIf { it.isJsonObject }?.asJsonObject ?: return@forEach
            if (path(o, "type")?.asString != "GRIFFIN") return@forEach
            griffin = maxOf(griffin, rarities.indexOf(path(o, "tier")?.asString ?: ""))
        }

        return FinderFacts(stats, sPlus, s, items, griffin, stars)
    }
}
