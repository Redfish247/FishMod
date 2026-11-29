package fishmod.features.mining

import fishmod.utils.events.FishEvents
import fishmod.utils.rendering.FishDraw
import fishmod.utils.rendering.RenderHooks
import net.minecraft.client.Minecraft
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import fishmod.features.mining.MiningSettings as S

object PrecisionMining {

    private const val TTL_MS = 1500L
    private const val R = 0.15

    @Volatile private var spot: Vec3? = null
    @Volatile private var seen = 0L

    fun init() {
        FishEvents.particle.register { packet ->
            if (S.miningPrecision) fishmod.utils.debug.FishTrace.log("mining") { "particle ${packet.particle.type} at ${packet.x} ${packet.y} ${packet.z}" }
            if (S.miningPrecision && packet.particle.type === ParticleTypes.CRIT) {
                val p = Vec3(packet.x, packet.y, packet.z)
                val pp = Minecraft.getInstance().player
                if (pp != null && pp.position().distanceToSqr(p) < 64.0) { spot = p; seen = System.currentTimeMillis() }
            }
            false
        }
        FishEvents.worldChange.register { spot = null; false }
        RenderHooks.NO_DEPTH_FILLED.register { _, ps, vc ->
            val p = spot ?: return@register
            if (!S.miningPrecision) return@register
            if (System.currentTimeMillis() - seen > TTL_MS) { spot = null; return@register }
            val pl = Minecraft.getInstance().player ?: return@register
            val b = AABB(p.x - R, p.y - R, p.z - R, p.x + R, p.y + R, p.z + R)
            val eye = pl.getEyePosition(1f)
            val looking = b.inflate(0.05).clip(eye, eye.add(pl.getViewVector(1f).scale(8.0))).isPresent
            val col = if (looking) S.miningPrecisionLookColor else S.miningPrecisionColor
            FishDraw.fillBox(ps, vc, b, Mining.alpha(col, S.miningPrecisionOpacity))
            Mining.outline(ps, vc, b, Mining.alpha(col, 100), 2f)
        }
    }
}
