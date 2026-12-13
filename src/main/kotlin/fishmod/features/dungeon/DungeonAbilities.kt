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
            FishDiag.guard("DungeonAbilities.2", "ult reminder failed") { bossEvent(text.chatPlain.trim())?.let(::remind) }
            false
        }
    }

    private val ULT_AT = mapOf(
        DungeonRole.HEALER to ("§d§lUSE WISH!" to setOf("maxor", "goldor", "giants", "livid")),
        DungeonRole.TANK to ("§2§lUSE CASTLE OF STONE!" to setOf("goldor", "giants", "livid")),
        DungeonRole.ARCHER to ("§6§lUSE RAPID FIRE!" to setOf("giants", "storm", "dragons")),
    )

    fun testUlt(event: String, cls: String?) {
        val e = event.lowercase()
        val role = if (cls == null) DungeonRole.HEALER else DungeonRole.values().firstOrNull { it.name.equals(cls, true) }
        if (role == null || ULT_AT.values.none { e in it.second }) {
            FishUtil.addChatMessage(Component.literal("§cUsage: /fmult <maxor|goldor|giants|livid|storm|dragons> [healer|tank|archer]"))
            return
        }
        if (!remindUlt(e, role)) FishUtil.addChatMessage(Component.literal("§7No ult reminder for ${role.name.lowercase()} at $e"))
    }

    // idea from NoammAddons
    private fun bossEvent(s: String): String? = when {
        s.startsWith("⚠ Maxor is enraged!") -> "maxor"
        s.startsWith("[BOSS] Goldor: You have done it, you destroyed the factory") -> "goldor"
        s == "[BOSS] Sadan: My giants! Unleashed!" -> "giants"
        s.startsWith("[BOSS] Livid: I respect you for making it to here") -> "livid"
        else -> null
    }

    fun remind(event: String) {
        if (FishSettings.ultReminder) remindUlt(event, DungeonRole.getClass(Minecraft.getInstance().player))
    }

    private fun remindUlt(event: String, role: DungeonRole?): Boolean {
        val (title, at) = ULT_AT[role] ?: return false
        if (event !in at) return false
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
