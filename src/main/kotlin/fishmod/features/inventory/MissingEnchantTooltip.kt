package fishmod.features.inventory

import fishmod.features.hud.fishmodCustomDataTag
import fishmod.utils.FishKeys
import fishmod.utils.debug.FishDiag
import net.fabricmc.fabric.api.client.item.v1.ItemTooltipCallback
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper
import net.minecraft.client.Minecraft
import net.minecraft.network.chat.Component
import fishmod.features.extras.ExtrasSettings as S

object MissingEnchantTooltip {
    private val ARMOR = "protection growth rejuvenate respite thorns hecatomb blast_protection,fire_protection,projectile_protection strong_mana ferocious_mana mana_vampire hardened_mana"
    private val TYPES: List<Pair<String, List<List<String>>>> = listOf(
        "FISHING ROD" to "angler blessing caster charm corruption expertise frail luck_of_the_sea lure magnet piscary spiked_hook quick_bite",
        "SWORD" to "sharpness smite bane_of_arthropods critical cubism dragon_hunter ender_slayer execute,prosecute experience fire_aspect first_strike,triple_strike giant_killer,titan_killer impaling knockback lethality life_steal,syphon looting luck scavenger thunderlord,thunderbolt vampirism venomous vicious cleave champion smoldering divine_gift tabasco mana_steal",
        "BOW" to "power aiming chance cubism dragon_hunter flame impaling infinite_quiver overload piercing punch snipe toxophilite vicious smoldering divine_gift",
        "HELMET" to "$ARMOR respiration aqua_affinity big_brain transylvanian",
        "CHESTPLATE" to "$ARMOR true_protection counter_strike",
        "LEGGINGS" to "$ARMOR smarty_pants",
        "BOOTS" to "$ARMOR feather_falling depth_strider,frost_walker sugar_rush",
        "PICKAXE" to "efficiency experience fortune smelting_touch,silk_touch pristine compact",
        "DRILL" to "efficiency experience fortune smelting_touch,silk_touch pristine compact",
        "AXE" to "efficiency absorb",
    ).map { (t, s) -> t to s.split(' ').map { it.split(',') } }

    private val TYPE_RES: Map<String, Regex> = TYPES.associate { it.first to Regex("\\b" + it.first + "\\b") }

    private val RARITY =Regex("\\b(COMMON|UNCOMMON|RARE|EPIC|LEGENDARY|MYTHIC|DIVINE|SPECIAL|ULTIMATE)\\b")

    private fun pretty(id: String) = id.split('_').joinToString(" ") { it.replaceFirstChar(Char::uppercaseChar) }

    private fun held(): Boolean {
        val key = FishKeys.missingEnchants ?: return false
        val bound = KeyMappingHelper.getBoundKeyOf(key)
        return bound.type == fishmod.compat.GLFW.KEYSYM && fishmod.compat.GLFW.keyDown(Minecraft.getInstance().window, bound.value)
    }

    fun init() {
        ItemTooltipCallback.EVENT.register(ItemTooltipCallback { stack, _, _, lines ->
            if (!S.missingEnchantTooltip) return@ItemTooltipCallback
            if (lines.any { it.string.let { s -> s.startsWith("Missing enchants:") || s == "No missing enchants" || s.endsWith(" for missing enchants") } }) return@ItemTooltipCallback
            try {
                val tag = stack.fishmodCustomDataTag() ?: return@ItemTooltipCallback
                val groups = lines.asReversed().firstNotNullOfOrNull { line ->
                    val s = line.string.trim().uppercase()
                    if (RARITY.containsMatchIn(s)) TYPES.firstOrNull { TYPE_RES.getValue(it.first).containsMatchIn(s) }?.second else null
                } ?: return@ItemTooltipCallback
                if (!held()) {
                    lines.add(Component.literal("§8Hold " + FishKeys.missingEnchants!!.translatedKeyMessage.string + " for missing enchants"))
                    return@ItemTooltipCallback
                }
                val have = tag.getCompoundOrEmpty("enchantments").keySet()
                val missing = groups.filter { g -> g.none { it in have } }.map { g -> g.joinToString("/") { pretty(it) } }
                if (missing.isEmpty()) {
                    lines.add(Component.literal("§aNo missing enchants"))
                    return@ItemTooltipCallback
                }
                lines.add(Component.literal("§cMissing enchants:"))
                missing.chunked(3).forEach { lines.add(Component.literal("§c  " +it.joinToString(", "))) }
            } catch (e: Exception) {
                FishDiag.fail("MissingEnchantTooltip.1", "missing enchant tooltip failed", e)
            }
        })
    }
}
