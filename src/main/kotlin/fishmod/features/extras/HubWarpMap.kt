package fishmod.features.extras

import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.blaze3d.vertex.VertexConsumer
import fishmod.compat.cam
import fishmod.compat.curScreen
import fishmod.utils.SkyblockLocation
import fishmod.utils.debug.DevReload
import fishmod.utils.debug.FishDiag
import fishmod.utils.rendering.FishDraw
import fishmod.utils.rendering.RenderHooks
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.Minecraft
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.contents.objects.AtlasSprite
import net.minecraft.resources.Identifier
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import fishmod.features.extras.ExtrasSettings as S

object HubWarpMap {
    private class Warp(val name: String, val u: Double, val v: Double, val icon: String? = null) {
        private val title = names()[name] ?: name.replaceFirstChar { it.uppercase() }
        val label: Component = if (icon == null) Component.literal("§e$title")
            else Component.empty().append(Component.`object`(AtlasSprite(AtlasSprite.DEFAULT_ATLAS, Identifier.withDefaultNamespace("block/$icon")))).append(Component.literal(" §e$title"))
    }

    private fun names() = mapOf(
        "skull" to "Skull", "smold" to "Smoldering Tomb", "drag" to "Dragon's Nest", "void" to "Void Sepulture",
        "end" to "The End", "murk" to "Murkwater Loch", "isle" to "Crimson Isle", "nest" to "Spider's Den Top",
        "arachne" to "Arachne's Sanctuary", "spider" to "Spider's Den", "howl" to "Howling Cave", "park" to "The Park",
        "crypt" to "Crypts", "wiz" to "Wizard Tower", "da" to "Dark Auction", "gold" to "Gold Mine",
        "deep" to "Deep Caverns", "glowing" to "Glowing Mushroom Cave", "trapper" to "Trapper's Den",
        "dungeon" to "Dungeon Hub", "rift" to "The Rift", "basecamp" to "Glacite Basecamp",
        "mines" to "Dwarven Mines", "cn" to "Crystal Hollows", "forge" to "The Forge", "torrhus" to "Torrhus Canyon", "lotus" to "Lotus Atoll",
    )

    private const val PIN_R = 0.055
    private const val HIT_R2 = 0.09
    private val ZONE = AABB(-8.0, 66.0, -18.0, 10.0, 79.0, -5.5)
    private const val SEGMENTS = 12
    private val COS = DoubleArray(SEGMENTS + 1) { Math.cos(it * 2 * Math.PI / SEGMENTS) }
    private val SIN = DoubleArray(SEGMENTS + 1) { Math.sin(it * 2 * Math.PI / SEGMENTS) }

    private const val left = 6.6
    private const val width = -12.3
    private const val top = 76.0
    private const val height = 7.0
    private const val SURF_Z = -4.9
    

    private fun wx(w: Warp) = left + width * w.u
    private fun wy(w: Warp) = top - height * w.v
    private fun z(d: Double) = SURF_Z - d

    private fun mapWarps() = arrayOf(
        Warp("skull", 0.656, 0.23), Warp("smold", 0.692, 0.288), Warp("drag", 0.235, 0.43),
        Warp("void", 0.277, 0.40), Warp("end", 0.299, 0.463), Warp("murk", 0.118, 0.518),
        Warp("galatea", 0.168, 0.505), Warp("jungle", 0.226, 0.546), Warp("isle", 0.42, 0.478),
        Warp("nest", 0.445, 0.509), Warp("arachne", 0.36, 0.55), Warp("spider", 0.406, 0.610),
        Warp("howl", 0.265, 0.593), Warp("park", 0.304, 0.643), Warp("castle", 0.271, 0.646),
        Warp("crypt", 0.383, 0.670), Warp("hub", 0.412, 0.742), Warp("wiz", 0.383, 0.790),
        Warp("da", 0.364, 0.887), Warp("gold", 0.512, 0.670), Warp("barn", 0.533, 0.758),
        Warp("deep", 0.598, 0.556), Warp("glowing", 0.688, 0.670), Warp("desert", 0.621, 0.70),
        Warp("trapper", 0.765, 0.640), Warp("bayou", 0.53, 0.85, "mud"), Warp("lotus", 0.58, 0.93, "lily_pad"),
        Warp("torrhus", 0.09, 0.672, "red_sandstone"),
    )

    private fun sideWarps() = listOf(
        "garden" to "moss_block", "dungeon" to "mossy_stone_bricks", "rift" to "crying_obsidian",
        "basecamp" to "packed_ice", "mines" to "iron_ore", "cn" to "amethyst_block", "forge" to "blast_furnace_front_on",
    ).mapIndexed { i, (n, icon) -> Warp(n, 0.955, 0.29 + i * 0.085, icon) }.toTypedArray()

    @Volatile private var SIDE_WARPS = sideWarps()
    @Volatile private var ALL = mapWarps() + SIDE_WARPS
    private var devTick = 0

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
        if (DevReload.enabled && ++devTick % 20 == 0) { val s = sideWarps(); SIDE_WARPS = s; ALL = mapWarps() + s }
        val h = pick(p.eyePosition, p.getViewVector(1f))
        hovered = h
        val down = mc.options.keyAttack.isDown
        if (down && !attackWasDown && h != null && mc.curScreen == null) p.connection.sendCommand("warp ${h.name}")
        attackWasDown = down
    }

    private fun pick(eye: Vec3, look: Vec3): Warp? {
        if (Math.abs(look.z) <= 1e-4) return null
        val t = (z(0.0) - eye.z) / look.z
        if (t <= 0) return null
        val hx = eye.x + look.x * t
        val hy = eye.y + look.y * t
        var best: Warp? = null
        var bestD = HIT_R2
        for (w in ALL) {
            val dx = wx(w) - hx
            val dy = wy(w) + PIN_R * 2.2 - hy
            val d = dx * dx + dy * dy
            if (d < bestD) { bestD = d; best = w }
        }
        return best
    }

    private fun render(ctx: LevelRenderContext, ps: PoseStack, vc: VertexConsumer) {
        val pin = FishDraw.toFloats(S.hubWarpMapColor or (0xFF shl 24))
        val dark = floatArrayOf(pin[0] * 0.55f, pin[1] * 0.55f, pin[2] * 0.55f, 1f)
        val white = floatArrayOf(1f, 1f, 1f, 1f)
        val h = hovered
        for (w in ALL) if (w !== h) drawPin(ps, vc, w, 1.0, pin, dark, white)
        if (h != null) drawPin(ps, vc, h, 1.4, pin, dark, white)
        val eye = Minecraft.getInstance().cam.position()
        for (w in ALL) if (w !== h && w.icon != null) {
            val dx = if (w.icon != null) 0.12 * Math.signum(width) else 0.0
            text(ctx, ps, w.label, Vec3(wx(w) + dx, wy(w) - PIN_R * 0.4, z(0.03)), eye, false)
        }
        if (h != null) text(ctx, ps, Component.literal("§f/warp ").append(h.label), Vec3(wx(h), wy(h) + PIN_R * 6.5, z(0.05)), eye, true)
    }

    private fun text(ctx: LevelRenderContext, ps: PoseStack, c: Component, pos: Vec3, eye: Vec3, big: Boolean) {
        val k = if (big) 0.006 else 0.0034
        FishDraw.renderSeeThroughText(ctx, ps, c, pos, (pos.distanceTo(eye) * k).toFloat().coerceAtLeast(0.015f), -1, true)
    }

    private fun drawPin(ps: PoseStack, vc: VertexConsumer, w: Warp, scale: Double, fill: FloatArray, edge: FloatArray, dot: FloatArray) {
        val r = PIN_R * scale
        val x = wx(w)
        val y = wy(w)
        val cy = y + r * 2.2
        disc(ps, vc, x, cy, r * 1.15, z(0.004), edge)
        val tz = z(0.006)
        FishDraw.renderFilledQuad(ps, vc, arrayOf(
            Vec3(x - r * 0.75, cy - r * 0.6, tz), Vec3(x, y, tz), Vec3(x, y, tz), Vec3(x + r * 0.75, cy - r * 0.6, tz)), fill)
        disc(ps, vc, x, cy, r, z(0.008), fill)
        disc(ps, vc, x, cy, r * 0.4, z(0.012), dot)
    }

    private fun disc(ps: PoseStack, vc: VertexConsumer, x: Double, y: Double, r: Double, z: Double, rgba: FloatArray) {
        val c = Vec3(x, y, z)
        for (i in 0 until SEGMENTS step 2) FishDraw.renderFilledQuad(ps, vc, arrayOf(
            c, Vec3(x + COS[i] * r, y + SIN[i] * r, z), Vec3(x + COS[i + 1] * r, y + SIN[i + 1] * r, z), Vec3(x + COS[i + 2] * r, y + SIN[i + 2] * r, z)), rgba)
    }
}
