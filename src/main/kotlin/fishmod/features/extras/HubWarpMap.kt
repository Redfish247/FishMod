package fishmod.features.extras

import fishmod.compat.cam
import fishmod.compat.curScreen
import fishmod.utils.SkyblockLocation
import fishmod.utils.debug.FishDiag
import fishmod.utils.rendering.FishDraw
import fishmod.utils.rendering.RenderHooks
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents
import net.minecraft.client.Minecraft
import net.minecraft.network.chat.Component
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import fishmod.features.extras.ExtrasSettings as S

object HubWarpMap {
    private class Warp(val name: String, u: Float, v: Float) {
        val pos = Vec3(6.6 - 12.3 * u, 76.0 - 7.0 * v, WALL_Z)
    }

    private const val WALL_Z = -5.32
    private val ZONE = AABB(-8.0, 66.0, -18.0, 10.0, 79.0, -5.5)

    private val WARPS = listOf(
        Warp("skull", 0.656f, 0.23f), Warp("smold", 0.7f, 0.27f), Warp("drag", 0.182f, 0.425f),
        Warp("void", 0.316f, 0.41f), Warp("end", 0.312f, 0.498f), Warp("murk", 0.087f, 0.498f),
        Warp("galatea", 0.179f, 0.539f), Warp("jungle", 0.273f, 0.544f), Warp("isle", 0.455f, 0.48f),
        Warp("nest", 0.46f, 0.533f), Warp("arachne", 0.36f, 0.55f), Warp("spider", 0.423f, 0.611f),
        Warp("howl", 0.298f, 0.593f), Warp("park", 0.304f, 0.643f), Warp("castle", 0.285f, 0.686f),
        Warp("crypt", 0.391f, 0.685f), Warp("hub", 0.416f, 0.712f), Warp("wiz", 0.386f, 0.799f),
        Warp("da", 0.376f, 0.888f), Warp("gold", 0.533f, 0.645f), Warp("barn", 0.553f, 0.747f),
        Warp("deep", 0.617f, 0.546f), Warp("glowing", 0.669f, 0.627f), Warp("desert", 0.63f, 0.72f),
        Warp("trapper", 0.744f, 0.643f), Warp("mines", 0.905f, 0.827f), Warp("ch", 0.905f, 0.855f),
        Warp("forge", 0.904f, 0.895f), Warp("dragontail", 0.62f, 0.215f), Warp("wasteland", 0.673f, 0.247f),
        Warp("scarleton", 0.712f, 0.293f), Warp("garden", 0.165f, 0.808f), Warp("dungeon", 0.628f, 0.862f),
        Warp("rift", 0.752f, 0.855f), Warp("bayou", 0.447f, 0.953f), Warp("basecamp", 0.948f, 0.858f),
    )

    @Volatile private var active = false
    @Volatile private var hovered: Warp? = null
    private var attackWasDown = false

    fun init() {
        ClientTickEvents.END_CLIENT_TICK.register { mc ->
            try { tick(mc) } catch (t: Throwable) { FishDiag.fail("HubWarpMap.1", "warp map tick failed", t) }
        }
        RenderHooks.NO_DEPTH_FILLED.register { ctx, ps, vc -> if (active) render(ctx, ps, vc) }
    }

    private fun tick(mc: Minecraft) {
        val p = mc.player
        active = S.hubWarpMap && p != null && SkyblockLocation.`in`(SkyblockLocation.HUB) && ZONE.contains(p.position())
        if (!active || p == null) { hovered = null; attackWasDown = false; return }
        hovered = pick(p.eyePosition, p.getViewVector(1f))
        val down = mc.options.keyAttack.isDown
        val h = hovered
        if (down && !attackWasDown && h != null && mc.curScreen == null) p.connection.sendCommand("warp ${h.name}")
        attackWasDown = down
    }

    private fun pick(eye: Vec3, look: Vec3): Warp? {
        if (look.z <= 1e-4) return null
        val t = (WALL_Z - eye.z) / look.z
        if (t <= 0) return null
        val hx = eye.x + look.x * t
        val hy = eye.y + look.y * t
        return WARPS.map { it to (it.pos.x - hx) * (it.pos.x - hx) + (it.pos.y - hy) * (it.pos.y - hy) }
            .filter { it.second < 0.0144 }.minByOrNull { it.second }?.first
    }

    private fun render(ctx: net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext, ps: com.mojang.blaze3d.vertex.PoseStack, vc: com.mojang.blaze3d.vertex.VertexConsumer) {
        val rgb = S.hubWarpMapColor and 0xFFFFFF
        val h = hovered
        for (w in WARPS) {
            val r = if (w === h) 0.09 else 0.05
            FishDraw.fillBox(ps, vc, AABB(w.pos.x - r, w.pos.y - r, WALL_Z - 0.01, w.pos.x + r, w.pos.y + r, WALL_Z), (if (w === h) 0xFF shl 24 else 0xAA shl 24) or rgb)
        }
        if (h != null) {
            val eye = Minecraft.getInstance().cam.position()
            val label = Vec3(h.pos.x, h.pos.y + 0.25, WALL_Z - 0.05)
            FishDraw.renderSeeThroughText(ctx, ps, Component.literal("§f/warp §e${h.name}"), label, (label.distanceTo(eye) * 0.004).toFloat().coerceAtLeast(0.02f), 0xFF shl 24 or rgb, true)
        }
    }
}
