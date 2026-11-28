package fishmod.features.mining

import fishmod.utils.events.chatRaw
import fishmod.utils.events.FishEvents
import fishmod.utils.events.registerPacket
import fishmod.utils.rendering.FishDraw
import fishmod.utils.rendering.RenderHooks
import net.fabricmc.fabric.api.event.player.UseBlockCallback
import net.minecraft.client.Minecraft
import net.minecraft.world.InteractionResult
import net.minecraft.core.BlockPos
import net.minecraft.network.chat.Component
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket
import net.minecraft.network.protocol.game.ClientboundSectionBlocksUpdatePacket
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import java.util.concurrent.ConcurrentHashMap
import fishmod.features.mining.MiningSettings as S

object PowderChests {

    private const val MAX_DIST_SQ = 15.0 * 15.0
    private const val TTL_MS = 60_000L
    private val chests = ConcurrentHashMap<BlockPos, Long>()
    private val opened = ConcurrentHashMap.newKeySet<BlockPos>()

    fun init() {
        registerPacket(ClientboundBlockUpdatePacket::class.java, ClientboundSectionBlocksUpdatePacket::class.java, gate = { S.miningChests }) { packet ->
            if (S.miningChests) when (packet) {
                is ClientboundBlockUpdatePacket -> onBlock(packet.pos, packet.blockState)
                is ClientboundSectionBlocksUpdatePacket -> packet.runUpdates(::onBlock)
            }
            false
        }
        FishEvents.worldChange.register { chests.clear(); opened.clear(); false }
        UseBlockCallback.EVENT.register(UseBlockCallback { _, level, _, hit ->
            if (level.isClientSide && chests.remove(hit.blockPos) != null) opened.add(hit.blockPos.immutable())
            InteractionResult.PASS
        })
        RenderHooks.GIZMO.register { _ ->
            if (!S.miningChests || chests.isEmpty()) return@register
            val pp = Minecraft.getInstance().player?.position() ?: return@register
            val now = System.currentTimeMillis()
            for ((p, t) in chests) {
                val c = Vec3.atCenterOf(p)
                if (c.distanceToSqr(pp) > 36.0) continue
                val left = ((TTL_MS - (now - t)) / 1000).coerceAtLeast(0)
                FishDraw.gizmoText(Component.literal("${left}s"), c.add(0.0, 0.8, 0.0), 0.6f, ageColor((now - t).toFloat() / TTL_MS), true)
            }
        }
        RenderHooks.NO_DEPTH_FILLED.register { _, ps, vc ->
            if (!S.miningChests || chests.isEmpty()) return@register
            val now = System.currentTimeMillis()
            val lvl = Minecraft.getInstance().level
            chests.entries.removeIf { now - it.value > TTL_MS }
            opened.removeIf { lvl != null && !lvl.getBlockState(it).`is`(Blocks.CHEST) }
            val start = Mining.lineStart()
            val pp = Minecraft.getInstance().player?.position()
            val nearest = if (pp == null) null else chests.keys.minByOrNull { Vec3.atCenterOf(it).distanceToSqr(pp) }
            for ((p, t) in chests) {
                val col = ageColor((now - t).toFloat() / TTL_MS)
                val b = AABB(p.x + 0.0625, p.y.toDouble(), p.z + 0.0625, p.x + 0.9375, p.y + 0.875, p.z + 0.9375)
                FishDraw.fillBox(ps, vc, b, Mining.alpha(col, S.miningChestOpacity))
                Mining.outline(ps, vc, b, Mining.alpha(col, 100), 2f)
                if (S.miningChestLine && p == nearest) FishDraw.screenLine(ps, vc, start, Vec3.atCenterOf(p), Mining.alpha(col, 100), S.miningChestLineWidth.toFloat())
            }
        }
    }

    private fun ageColor(f: Float): Int {
        val k = f.coerceIn(0f, 1f)
        val r = (255 * minOf(1f, k * 2)).toInt()
        val g = (255 * minOf(1f, (1 - k) * 2)).toInt()
        return (0xFF shl 24) or (r shl 16) or (g shl 8)
    }

    private fun onBlock(pos: BlockPos, st: BlockState) {
        val p = Minecraft.getInstance().player ?: return
        if (st.`is`(Blocks.CHEST)) {
            fishmod.utils.debug.FishTrace.log("mining") { "chest update at $pos dist=${"%.1f".format(Math.sqrt(p.position().distanceToSqr(Vec3.atCenterOf(pos))))} hollows=${Mining.inHollows()} tracked=${chests.size}" }
            if (!Mining.inHollows()) return
            if (pos !in opened && p.position().distanceToSqr(Vec3.atCenterOf(pos)) <= MAX_DIST_SQ) chests[pos.immutable()] = System.currentTimeMillis()
        } else chests.remove(pos)
    }
}
