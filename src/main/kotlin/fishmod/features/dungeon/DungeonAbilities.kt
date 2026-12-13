package fishmod.features.dungeon

import fishmod.compat.dropHeld
import fishmod.utils.SkyblockLocation
import fishmod.utils.FishKeys
import fishmod.utils.FishUtil
import fishmod.utils.config.values.FishSettings
import fishmod.utils.debug.FishDiag
import fishmod.utils.dungeon.DungeonRole
import fishmod.utils.events.FishEvents
import fishmod.utils.events.chatPlain
import fishmod.utils.sound.SoundManager
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents
import net.minecraft.client.Minecraft
import net.minecraft.network.chat.Component
import net.minecraft.sounds.SoundEvents

object DungeonAbilities {

    @JvmStatic
    fun init() {
        ClientTickEvents.END_CLIENT_TICK.register(ClientTickEvents.EndTick { mc ->
            var ult = false
            while (FishKeys.dungeonAbility.consumeClick()) ult = true
            var mini = false
            while (FishKeys.dungeonAbilityMini.consumeClick()) mini = true
            if (!FishSettings.dungeonAbilitiesEnabled || !SkyblockLocation.inDungeon()) return@EndTick

            if (ult) drop(mc, fullStack = false)
            if (mini) drop(mc, fullStack = true)
        })
        FishEvents.chat.register { text ->
            if (!FishSettings.ultReminder || !SkyblockLocation.inDungeon()) return@register false
            FishDiag.guard("DungeonAbilities.2", "ult reminder failed") { remindUlt(text.chatPlain.trim()) }
            false
        }
    }

    private val TEST_LINES = mapOf(
        "maxor" to "⚠ Maxor is enraged! ⚠",
        "goldor" to "[BOSS] Goldor: You have done it, you destroyed the factory...",
        "giants" to "[BOSS] Sadan: My giants! Unleashed!",
        "livid" to "[BOSS] Livid: I respect you for making it to here, but I'll be your undoing.",
    )

    fun testUlt(boss: String, cls: String?) {
        val line = TEST_LINES[boss.lowercase()]
        val role = if (cls == null) DungeonRole.HEALER else DungeonRole.values().firstOrNull { it.name.equals(cls, true) }
        if (line == null || role == null) {
            FishUtil.addChatMessage(Component.literal("§cUsage: /fmult <maxor|goldor|giants|livid> [healer|tank|archer]"))
            return
        }
        if (!remindUlt(line, role)) FishUtil.addChatMessage(Component.literal("§7No ult reminder for ${role.name.lowercase()} at $boss"))
    }

    // idea from NoammAddons
    private fun remindUlt(s: String, role: DungeonRole? = DungeonRole.getClass(Minecraft.getInstance().player)): Boolean {
        val maxor = s.startsWith("⚠ Maxor is enraged!")
        val giants = s == "[BOSS] Sadan: My giants! Unleashed!"
        val tankToo = giants ||
            s.startsWith("[BOSS] Goldor: You have done it, you destroyed the factory") ||
            s.startsWith("[BOSS] Livid: I respect you for making it to here")
        if (!maxor && !tankToo) return false
        val title = when (role) {
            DungeonRole.HEALER -> "§d§lUSE WISH!"
            DungeonRole.TANK -> if (tankToo) "§2§lUSE CASTLE OF STONE!" else return false
            DungeonRole.ARCHER -> if (giants) "§6§lUSE RAPID FIRE!" else return false
            else -> return false
        }
        FishUtil.forceTitle(Component.literal(title), Component.empty(), 2000)
        SoundManager.play(SoundEvents.NOTE_BLOCK_PLING.value(), 1f, 2f, "ultReminder", 1000)
        return true
    }

    private fun drop(mc: Minecraft, fullStack: Boolean) {
        val p = mc.player ?: return
        if (p.mainHandItem.isEmpty) return
        FishDiag.guard("DungeonAbilities.1", "dungeon ability drop failed (fullStack=$fullStack)") { p.dropHeld(fullStack) }
    }
}
