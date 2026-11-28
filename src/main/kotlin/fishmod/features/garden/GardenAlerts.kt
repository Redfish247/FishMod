package fishmod.features.garden

import fishmod.features.garden.visitors.Visitors

import fishmod.utils.FishUtil
import net.minecraft.sounds.SoundEvents
import fishmod.features.garden.GardenSettings as S

object GardenAlerts {

    private var lines: List<String> = emptyList()
    private var until = 0L

    private val RARITY = mapOf(
        "COMMON" to "§f", "UNCOMMON" to "§a", "RARE" to "§9", "EPIC" to "§5", "LEGENDARY" to "§6",
        "MYTHIC" to "§d", "DIVINE" to "§b", "SPECIAL" to "§c", "VERY_SPECIAL" to "§c",
    )

    fun rarityColor(vararg names: String): String? {
        for (n in names) {
            val id = fishmod.utils.networth.ItemsDb.idFor(n.trim()) ?: continue
            val tier = fishmod.utils.networth.ItemsDb.get(id)?.get("tier")?.asString ?: continue
            return RARITY[tier]
        }
        return null
    }

    fun names(csv: String) = csv.split(',').map { it.trim() }.filter { it.isNotEmpty() }

    val CROP_DROPS = listOf("Cropie", "Squash", "Fermento", "Helianthus", "Burrowing Spores")

    fun cropPicked(text: String) = S.gardenAlertCrops && CROP_DROPS.none { text.contains(it, true) }.let { unknown ->
        unknown || names(S.gardenAlertCropList).any { text.contains(it, true) } }

    fun rewardPicked(text: String) = S.gardenAlertRewards && names(S.gardenAlertRewardList).any { text.contains(it, true) }

    fun show(title: String, sub: String, sound: Boolean = true) {
        if (!S.gardenAlert) return
        lines = alertLines(title to sub)
        until = System.currentTimeMillis() + S.gardenAlertSeconds.coerceIn(1, 15) * 1000L
        if (sound) FishUtil.sendSound2D(SoundEvents.EXPERIENCE_ORB_PICKUP, 1f, 1f)
    }

    private fun alertLines(t: Pair<String, String>) = listOf(t.first, t.second).filter { it.isNotEmpty() }

    private fun example(): List<String> = when {
        S.gardenAlertCrops && S.gardenRareCrop && S.gardenRareCropTitle -> alertLines(GardenWidgets.rareCropAlert("RARE CROP! Cropie"))
        S.gardenAlertRewards && S.gardenRareRewardWarn ->alertLines(Visitors.rareRewardAlert("Overgrown Grass"))
        else -> alertLines(GardenWidgets.rareCropAlert("RARE CROP! Cropie"))
    }

    fun init() {
        Garden.hud("Garden Drop Alert", "garden_alert", 160, 24,
            { S.gardenAlertX }, { S.gardenAlertX = it }, { S.gardenAlertY }, { S.gardenAlertY = it },
            { S.gardenAlertScale }, { S.gardenAlertScale = it },
            { S.gardenAlert && System.currentTimeMillis() < until }, { S.gardenAlert },
            example = ::example) { lines }
    }
}
