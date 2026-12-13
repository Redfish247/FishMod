package fishmod.features.diana

import com.mojang.brigadier.Command
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import fishmod.utils.FishMsg
import fishmod.utils.SkyblockLocation
import fishmod.utils.data.ItemTools
import fishmod.utils.events.FishEvents
import net.fabricmc.fabric.api.client.command.v2.ClientCommands
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents
import net.fabricmc.fabric.api.event.player.AttackBlockCallback
import net.fabricmc.fabric.api.event.player.UseBlockCallback
import net.fabricmc.fabric.api.event.player.UseItemCallback
import net.minecraft.client.Minecraft
import net.minecraft.core.BlockPos
import net.minecraft.world.InteractionResult

object Diana {

    private val SPADES = setOf("ANCESTRAL_SPADE", "ARCHAIC_SPADE", "DEIFIC_SPADE")

    @JvmField val testMode: Boolean = java.lang.Boolean.getBoolean("fishmod.dianaTest")

    @JvmStatic var hasSpade = false; private set
    @JvmStatic var holdingSpade = false; private set
    private var holdStartMs = 0L
    private var lastHoldMs = 0L
    private var tick = 0

    val recentClicks = HashMap<BlockPos, Long>()
    var lastClickedWaypoint: BlockPos? = null

    @JvmStatic fun inHub(): Boolean = testMode || SkyblockLocation.`in`(SkyblockLocation.HUB)

    @JvmStatic fun hudContext(): Boolean = inHub() && (hasSpade || fishmod.utils.MayorApi.isDianaRitualActive())

    @JvmStatic fun active(): Boolean = inHub() && hasSpade

    fun clickedRecently(pos: BlockPos): Boolean =
        recentClicks[pos]?.let { System.currentTimeMillis() - it < 4000 } ?: false

    @JvmStatic
    fun init() {
        ClientTickEvents.END_CLIENT_TICK.register { mc ->
            val p = mc.player ?: return@register
            val now = System.currentTimeMillis()
            val sb = testMode || SkyblockLocation.inSkyblock()
            if (tick++ % 20 == 0) hasSpade = sb && p.inventory.nonEquipmentItems.any { ItemTools.getId(it) in SPADES }
            holdingSpade = sb && ItemTools.getId(p.mainHandItem)?.contains("SPADE") == true
            if (holdingSpade) {
                if (now - lastHoldMs > 200) holdStartMs = now
                lastHoldMs = now
            }
            if (tick % 100 == 0) recentClicks.entries.removeIf { now - it.value > 4000 }
        }
        AttackBlockCallback.EVENT.register(AttackBlockCallback { _, level, _, pos, _ ->
            if (level.isClientSide && inHub()) onBlockClick(pos)
            InteractionResult.PASS
        })
        UseBlockCallback.EVENT.register(UseBlockCallback { player, level, hand, hit ->
            if (level.isClientSide && inHub()) {
                val name = player.getItemInHand(hand).hoverName.string
                if (name.contains("Spade")) {
                    onBlockClick(hit.blockPos)
                    SpadeGuess.onSpadeUse()
                }
            }
            InteractionResult.PASS
        })
        UseItemCallback.EVENT.register(UseItemCallback { player, level, hand ->
            if (level.isClientSide && inHub() && player.getItemInHand(hand).hoverName.string.contains("Spade")) SpadeGuess.onSpadeUse()
            InteractionResult.PASS
        })
        FishEvents.worldChange.register {
            recentClicks.clear(); lastClickedWaypoint = null
            false
        }

        DianaTitles.init()
        DianaWaypoints.init()
        BurrowDetector.init()
        SpadeGuess.init()
        ArrowGuess.init()
        DianaWarp.init()
        RareMobs.init()
        MythosHitbox.init()
        DianaTracker.init()
        SphinxSolver.init()
        CrownOfAvarice.init()
        if (testMode) runCatching { Class.forName("fishmod.devcmd.DianaHarness").getField("INSTANCE").get(null) as Runnable }.getOrNull()?.run()
    }

    fun onBlockClick(pos: BlockPos) {
        recentClicks[pos] = System.currentTimeMillis()
        val wp = DianaWaypoints.findDiggable(pos) ?: return
        wp.clicked = true
        lastClickedWaypoint = wp.pos
        if (wp.type == WpType.ARROW) ArrowGuess.onGuessClicked(wp.pos)
    }

    fun player() = Minecraft.getInstance().player

    fun command(): LiteralArgumentBuilder<FabricClientCommandSource> {
        fun run(f: () -> Unit) = Command<FabricClientCommandSource> { f(); 1 }
        return ClientCommands.literal("diana")
            .then(ClientCommands.literal("clear").executes(run { DianaWaypoints.clearAll(); FishMsg.send("§aDiana waypoints cleared.") }))
            .then(ClientCommands.literal("resetsession").executes(run { DianaTracker.resetSession() }))
            .then(ClientCommands.literal("testdrop")
                .executes(run { DianaTracker.testDrop("LOOTING_7") })
                .then(ClientCommands.argument("key", com.mojang.brigadier.arguments.StringArgumentType.word()).executes { c ->
                    val k = com.mojang.brigadier.arguments.StringArgumentType.getString(c, "key")
                    if (!DianaTracker.testDrop(k)) FishMsg.send("§cUnknown drop key $k")
                    1
                }))
            .then(ClientCommands.literal("testchat")
                .then(ClientCommands.argument("line", com.mojang.brigadier.arguments.StringArgumentType.greedyString()).executes { c ->
                    DianaTracker.testChat(com.mojang.brigadier.arguments.StringArgumentType.getString(c, "line"))
                    1
                }))
    }
}
