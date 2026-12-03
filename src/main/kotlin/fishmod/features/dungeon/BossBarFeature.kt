package fishmod.features.dungeon

import fishmod.utils.debug.FishDiag
import fishmod.mixin.accessors.LerpingBossEventAccessor
import fishmod.utils.SkyblockLocation
import fishmod.utils.config.values.DungeonSettings
import fishmod.utils.dungeon.BossPhase
import net.minecraft.client.gui.components.LerpingBossEvent
import net.minecraft.network.chat.Component
import java.util.Locale
import kotlin.math.roundToInt

object BossBarFeature {

    private var lastName: Component? = null
    private var lastPercent = Float.NaN
    private var lastOut: Component? = null
    private var missName: Component? = null

    @JvmStatic
    fun appendHealth(instance: LerpingBossEvent, name: Component): Component {
        if (!DungeonSettings.bossHpNumbers || !SkyblockLocation.inDungeon()) return name
        val accessor = instance as? LerpingBossEventAccessor ?: run { FishDiag.fail("BossBarFeature.1", "LerpingBossEventAccessor mixin not applied"); return name }
        val percent = accessor.targetPercent
        if (name === lastName && percent == lastPercent) lastOut?.let { return it }
        if (name === missName) return name
        val maxHealth = getMaxHealth(name) ?: run { missName = name; return name }
        val currentHealth = (percent * maxHealth).roundToInt().toFloat()

        val out = name.copy().append(
            Component.literal(" §r§8- §a${formatHealth(currentHealth)}§7/§a${formatHealth(maxHealth)}§c❤")
        )
        lastName = name
        lastPercent = percent
        lastOut = out
        return out
    }

    private fun getMaxHealth(nameComponent: Component): Float? {
        val name = nameComponent.string.replace(fishmod.utils.FishConstants.STRIP_COLOR_REGEX, "").trim()
        val floor = BossPhase.getFloor()
        val master = floor?.startsWith("M", ignoreCase = true) == true
        val floorNum = floor?.filter { it.isDigit() }?.toFloatOrNull() ?: 0f

        return when (name) {
            "The Watcher" -> 12f + floorNum
            "Thorn" -> if (master) 6f else 4f
            "Maxor" -> if (master) 800_000_000f else 100_000_000f
            "Storm" -> if (master) 1_000_000_000f else 400_000_000f
            "Goldor" -> if (master) 1_200_000_000f else 750_000_000f
            "Necron" -> if (master) 1_400_000_000f else 1_000_000_000f
            else -> null
        }
    }

    private fun formatHealth(health: Float): String = when {
        health >= 1_000_000_000 -> {
            val h = health / 1_000_000_000f
            if (h % 1f == 0f) "${h.toInt()}B" else String.format(Locale.US, "%.1fB", h)
        }
        health >= 1_000_000 -> "${(health / 1_000_000f).toInt()}M"
        health >= 1000 -> "${(health / 1000f).toInt()}k"
        else -> health.toInt().toString()
    }
}
