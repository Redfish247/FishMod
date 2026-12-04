package fishmod.features.hud

import fishmod.features.dungeon.trackers.CroesusPrices
import fishmod.utils.networth.NwConstants
import fishmod.utils.debug.FishDiag
import net.minecraft.world.item.ItemStack

object ModifierValue {

    @JvmStatic
    fun calc(stack: ItemStack): Double {
        val tag = stack.fishmodCustomDataTag() ?: return 0.0
        var v = 0.0

        tag.getCompound("enchantments").ifPresent { ench ->
            for (k in ench.keySet()) {
                val name = k.uppercase()
                val lvl = ench.getIntOr(k, 0)
                FishDiag.check(lvl in 0..20, "ModifierValue.4") { "enchant $name level out of range: $lvl" }
                if (lvl <= 0) continue
                if (NwConstants.IGNORED_ENCHANTMENTS[name] == lvl) continue
                val priced = when {
                    name in NwConstants.STACKING_ENCHANTMENTS -> enchPrice(name, 1)
                    name == "LOOTING" && lvl >= 6 -> enchPrice("LOOTING_NEW", lvl)
                    else -> enchPrice(name, lvl)
                }
                v += priced * NwConstants.ENCHANTMENTS
                fishmod.utils.debug.FishTrace.log("net") { "ench $k=$lvl -> ${priced.toLong()}" }
            }
        }

        tag.getList("ability_scroll").ifPresent { scrolls ->
            for (i in scrolls.indices) {
                val s = scrolls.getStringOr(i, "")
                if (s.isNotBlank()) v += CroesusPrices.cachedPrice(s) * NwConstants.NECRON_BLADE_SCROLL
            }
        }

        val hpb = tag.getIntOr("hot_potato_count", 0)
        FishDiag.check(hpb in 0..15, "ModifierValue.1") { "hot_potato_count out of range: $hpb" }
        if (hpb > 0) {
            v += CroesusPrices.cachedPrice("HOT_POTATO_BOOK") * minOf(hpb, 10)
            if (hpb > 10) v += CroesusPrices.cachedPrice("FUMING_POTATO_BOOK") * (hpb - 10) * NwConstants.FUMING_POTATO_BOOK
        }

        // A recomb on an accessory doesn't raise its market price (a 1k Spider Talisman showed 5.7M), so skip it there.
        if (tag.getIntOr("rarity_upgrades", 0) >= 1 && !fishmod.utils.data.ItemTools.containsLore(stack, "ACCESSORY")) v +=CroesusPrices.cachedPrice("RECOMBOBULATOR_3000") * NwConstants.RECOMBOBULATOR

        val stars = maxOf(tag.getIntOr("upgrade_level", 0), tag.getIntOr("dungeon_item_level", 0))
        for (i in 6..stars) {
            val idx = i - 6
            if (idx < NwConstants.MASTER_STARS.size) v += CroesusPrices.cachedPrice(NwConstants.MASTER_STARS[idx])
        }

        tag.getCompound("gems").ifPresent { gems ->
            for (k in gems.keySet()) {
                if (k.endsWith("_gem")) continue
                val tier = gems.getStringOr(k, "")
                if (tier.isBlank()) continue
                val type = k.substringBefore("_")
                v += CroesusPrices.cachedPrice("${tier}_${type}_GEM")
            }
        }

        fishmod.utils.debug.FishTrace.log("net") { "keys ${tag.keySet()} runes=${tag.get("runes")} gems=${tag.get("gems")}" }
        tag.getCompound("runes").ifPresent { runes ->
            runes.keySet().firstOrNull()?.let { type ->
                v += CroesusPrices.cachedPrice("RUNE_${type.uppercase()}_${runes.getIntOr(type, 1)}") * NwConstants.RUNES
            }
        }

        NwConstants.REFORGES[tag.getStringOr("modifier", "")]?.let { v += CroesusPrices.cachedPrice(it) }

        if (tag.getIntOr("art_of_war_count", 0) > 0) v += CroesusPrices.cachedPrice("THE_ART_OF_WAR") * NwConstants.ART_OF_WAR

        for (key in listOf("drill_part_upgrade_module", "drill_part_fuel_tank", "drill_part_engine")) {
            val part = tag.getStringOr(key, "")
            if (part.isNotBlank()) v += CroesusPrices.cachedPrice(part.uppercase()) * NwConstants.DRILL_PART
        }
        if (tag.getIntOr("wood_singularity_count", 0) > 0) v += CroesusPrices.cachedPrice("WOOD_SINGULARITY") * NwConstants.WOOD_SINGULARITY
        if (tag.getIntOr("tuned_transmission", 0) > 0) v += CroesusPrices.cachedPrice("TRANSMISSION_TUNER") * tag.getIntOr("tuned_transmission", 0) * NwConstants.TUNED_TRANSMISSION
        if (tag.getIntOr("jalapeno_count", 0) > 0) v += CroesusPrices.cachedPrice("JALAPENO_BOOK") * NwConstants.JALAPENO_BOOK
        if (tag.getIntOr("farming_for_dummies_count", 0) > 0) v += CroesusPrices.cachedPrice("FARMING_FOR_DUMMIES") * tag.getIntOr("farming_for_dummies_count", 0) * NwConstants.FARMING_FOR_DUMMIES
        tag.getStringOr("talisman_enrichment", "").takeIf { it.isNotBlank() }?.let { v += CroesusPrices.cachedPrice("TALISMAN_ENRICHMENT_${it.uppercase()}") * NwConstants.ENRICHMENT }

        FishDiag.check(!v.isNaN(), "ModifierValue.3") { "modifier sum NaN" }
        return v
    }

    private fun enchPrice(name: String, lvl: Int): Double {
        val exact = CroesusPrices.cachedPrice("ENCHANTMENT_${name}_$lvl")
        if (exact > 0.0) return exact
        for (l in lvl - 1 downTo 1) {
            val p = CroesusPrices.cachedPrice("ENCHANTMENT_${name}_$l")
            if (p > 0.0) return if (name == "CHIMERA") p else p * (1 shl (lvl - l))
        }
        return 0.0
    }
}
