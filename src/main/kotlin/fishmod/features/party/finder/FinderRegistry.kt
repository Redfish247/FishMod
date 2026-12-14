package fishmod.features.party.finder

import com.google.gson.Gson

object FinderRegistry {
    class Stat(val label: String = "", val short: String = "", val max: Double = 0.0)

    class Act(
        val id: String = "", val label: String = "", val hypixel: Boolean = false, val npc: String? = null,
        val modeLabel: String = "", val modes: List<String> = emptyList(), val roles: List<String> = emptyList(),
        val multiRole: Boolean = false, val max: Int = 0, val stats: List<String> = emptyList(),
        val items: List<String> = emptyList(), val rules: List<String> = emptyList(),
        val tierCaps: Map<String, Int>? = null, val prices: Map<String, List<Long>>? = null,
    ) {
        fun tierCap(mode: String): Int = tierCaps?.get(mode) ?: 0
        fun price(mode: String, tier: Int): Long = prices?.get(mode)?.getOrNull(tier - 1) ?: 0L
    }

    class Data(
        val v: Int = 0, val noteMax: Int = 40, val rulesMax: Int = 8,
        val floors: List<String> = emptyList(), val ranks: List<String> = emptyList(),
        val classes: List<String> = emptyList(), val rarities: List<String> = emptyList(),
        val ruleLabels: Map<String, String> = emptyMap(), val stats: Map<String, Stat> = emptyMap(),
        val items: Map<String, String> = emptyMap(), val acts: List<Act> = emptyList(),
    )

    val data: Data by lazy {
        FinderRegistry::class.java.getResourceAsStream("/assets/fishmod/finder-registry.json")!!
            .reader(Charsets.UTF_8).use { Gson().fromJson(it, Data::class.java) }
    }

    fun act(id: String): Act? = data.acts.firstOrNull { it.id == id }
    fun statShort(id: String): String = data.stats[id]?.short ?: id
    fun itemLabel(id: String): String = data.items[id] ?: id
}
