package fishmod.features.mining

import fishmod.utils.events.FishEvents
import fishmod.utils.rendering.FishDraw
import fishmod.utils.rendering.RenderHooks
import net.minecraft.client.Minecraft
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.world.level.ClipContext
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import fishmod.features.mining.MiningSettings as S

object PrecisionMining {

    private const val TTL_MS = 1500L
    private const val R = 0.07

    @Volatile private var spot: Vec3? = null
    @Volatile private var block: BlockPos? = null
    @Volatile private var broken: Vec3? = null

    private fun attached(p: Vec3): BlockPos? {
        val lvl = Minecraft.getInstance().level ?: return null
        val base = BlockPos.containing(p)
        return (sequenceOf(base) + Direction.entries.asSequence().map { base.relative(it) })
            .filter { !lvl.getBlockState(it).isAir }
            .minByOrNull { AABB(it).distanceToSqr(p) }
    }
    private fun isOre(st: net.minecraft.world.level.block.state.BlockState): Boolean {
        val b = st.block
        return fishmod.features.mining.MiningBlocks.pity(st) != null || (b in MiningBlocks.CONVERT_INTO_BEDROCK && b != net.minecraft.world.level.block.Blocks.STONE && b != net.minecraft.world.level.block.Blocks.COBBLESTONE)
    }
    @Volatile private var seen = 0L

    fun init() {
        FishEvents.gateParticle { S.miningPrecision }
        FishEvents.particle.register { packet ->
            if (S.miningPrecision) fishmod.utils.debug.FishTrace.log("mining") { "particle ${packet.particle.type} at ${packet.x} ${packet.y} ${packet.z}" }
            if (S.miningPrecision && packet.particle.type === ParticleTypes.CRIT && Mining.inMiningIsland()) {
                val p = Vec3(packet.x, packet.y, packet.z)
                val pp = Minecraft.getInstance().player
                val dead = broken
                if (pp != null && pp.position().distanceToSqr(p) < 64.0 && (dead == null || dead.distanceToSqr(p) > 0.25)) {
                    val bp = attached(p)
                    if (bp != null && isOre(Minecraft.getInstance().level!!.getBlockState(bp))) { broken = null; spot = p; block = bp; seen = System.currentTimeMillis() }
                }
            }
            false
        }
        FishEvents.worldChange.register { spot = null; false }
        RenderHooks.NO_DEPTH_FILLED.register { _, ps, vc ->
            val p = spot ?: return@register
            if (!S.miningPrecision) return@register
            if (System.currentTimeMillis() - seen > TTL_MS) { spot = null; return@register }
            val pl = Minecraft.getInstance().player ?: return@register
            val bp = block
            if (bp != null && pl.level().getBlockState(bp).isAir) { broken = p; spot = null; return@register }
            val b = AABB(p.x - R, p.y - R, p.z - R, p.x + R, p.y + R, p.z + R)
            val eye = pl.getEyePosition(1f)
            val hit = pl.level().clip(ClipContext(eye, p, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, pl))
            if (hit.type == HitResult.Type.BLOCK && hit.blockPos != bp && hit.location.distanceToSqr(eye) < p.distanceToSqr(eye) - 0.04) return@register
            val looking = b.inflate(0.05).clip(eye, eye.add(pl.getViewVector(1f).scale(8.0))).isPresent
            val col = if (looking) S.miningPrecisionLookColor else S.miningPrecisionColor
            FishDraw.fillBox(ps, vc, b, Mining.alpha(col, S.miningPrecisionOpacity))
            Mining.outline(ps, vc, b, Mining.alpha(col, 100), 2f)
        }
    }
}
