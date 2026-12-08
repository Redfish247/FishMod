package fishmod.features.dungeon

import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.blaze3d.vertex.VertexConsumer
import fishmod.utils.SkyblockLocation
import fishmod.utils.config.values.FishSettings
import fishmod.utils.debug.FishDiag
import fishmod.utils.events.FishEvents
import fishmod.utils.rendering.FishDraw
import fishmod.utils.rendering.RenderHooks
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.world.phys.Vec3

object MageBeam {

    private class Beam(val points: MutableList<Vec3> = ArrayList(), var lastTick: Int = 0)

    private val beams = ArrayList<Beam>()
    private var tick = 0
    private const val MAX_BEAMS = 256

    @JvmStatic
    fun init() {
        ClientTickEvents.END_CLIENT_TICK.register {
            tick++
            try {
                beams.removeAll { tick - it.lastTick > FishSettings.mageBeamDurationTicks.coerceIn(1, 100) }
            } catch (e: Exception) {
                FishDiag.fail("MageBeam.3", "mage beam expiry failed", e)
            }
        }

        FishEvents.gateParticle { FishSettings.mageBeamEnabled && SkyblockLocation.inDungeon() }
        FishEvents.particle.register { packet ->
            if (!FishSettings.mageBeamEnabled || !SkyblockLocation.inDungeon()) return@register false
            if (packet.particle.type !== ParticleTypes.FIREWORK) return@register false
            try {
                val p = Vec3(packet.x, packet.y, packet.z)
                val recent = beams.lastOrNull()
                if (recent != null && tick - recent.lastTick < 2 && inLine(recent.points, p)) {
                    recent.points.add(p); recent.lastTick = tick
                } else {
                    beams.add(Beam(arrayListOf(p), tick))
                }
                if (beams.size > MAX_BEAMS) beams.subList(0, beams.size - MAX_BEAMS).clear()
            } catch (e: Exception) {
                FishDiag.fail("MageBeam.2", "mage beam particle tracking failed (${beams.size} beams)", e)
            }
            FishSettings.mageBeamHideParticles
        }

        RenderHooks.GIZMO.register { _ ->
            if (FishSettings.mageBeamDepth) try { renderGizmo() } catch (e: Exception) { FishDiag.fail("MageBeam.4", "mage beam gizmo render failed", e) }
        }
        RenderHooks.NO_DEPTH_LINE.register { _, m, vc ->
            if (!FishSettings.mageBeamDepth) try { render(m, vc) } catch (e: Exception) { FishDiag.fail("MageBeam.5", "mage beam line render failed", e) }
        }
    }

    private fun renderGizmo() {
        if (!FishSettings.mageBeamEnabled) return
        val argb = FishSettings.mageBeamColor
        for (beam in beams) {
            if (beam.points.size < 8) continue
            for (i in 1 until beam.points.size) FishDraw.gizmoLine(beam.points[i - 1], beam.points[i], argb)
        }
    }

    private fun inLine(points: List<Vec3>, next: Vec3): Boolean {
        if (points.size <= 1) return true
        val last = points.last()
        return last.subtract(points[0]).normalize().dot(next.subtract(last).normalize()) > 0.99
    }

    private fun render(matrices: PoseStack, vc: VertexConsumer) {
        if (!FishSettings.mageBeamEnabled) return
        val rgba = FishDraw.toFloats(FishSettings.mageBeamColor)
        for (beam in beams) {
            if (beam.points.size < 8) continue
            for (i in 1 until beam.points.size) {
                FishDraw.renderLine(matrices, vc, beam.points[i - 1], beam.points[i], rgba)
            }
        }
    }
}
