package fishmod.features.dungeon.floor7.dragons
import fishmod.compat.hudHidden

import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.blaze3d.vertex.VertexConsumer
import fishmod.features.FishHudEditor
import fishmod.features.HudExample
import fishmod.features.HudPreview
import fishmod.utils.config.values.FishSettings
import fishmod.utils.data.EntityTools
import fishmod.utils.dungeon.BossPhase
import fishmod.utils.events.FishEvents
import fishmod.utils.events.registerPacket
import fishmod.utils.rendering.FishDraw
import fishmod.utils.rendering.RenderHooks
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientEntityEvents
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.fabricmc.fabric.api.event.player.AttackEntityCallback
import net.minecraft.world.InteractionResult
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.core.BlockPos
import net.minecraft.network.chat.Component
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket
import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket
import net.minecraft.network.protocol.game.ClientboundSectionBlocksUpdatePacket
import net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket
import net.minecraft.network.protocol.game.ClientboundSetEquipmentPacket
import net.minecraft.network.protocol.game.ClientboundSoundPacket
import net.minecraft.world.entity.boss.enderdragon.EnderDragon
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import kotlin.math.sqrt
import fishmod.utils.debug.FishDiag

object WitherDragons {

    @Volatile var priorityDragon: WitherDragon = WitherDragon.NONE
    @Volatile var spawnRank: List<WitherDragon> = emptyList()
    @Volatile private var spawnsThisRun = 0
    private const val SCOREBOARD_GRACE = 40
    private var tick = 0L

    private fun on() = FishSettings.witherDragonsEnabled && BossPhase.inP5()

    @JvmStatic
    fun init() {
        FishHudEditor.register(
            "Wither Dragon Timer",
            { hudX() }, { v -> FishSettings.witherDragonsHudX = v },
            { FishSettings.witherDragonsHudY }, { v -> FishSettings.witherDragonsHudY = v },
            46, 12,
            { FishSettings.witherDragonsHudScale }, { v -> FishSettings.witherDragonsHudScale = v },
            { FishSettings.witherDragonsEnabled && FishSettings.witherDragonsTimerHud },
        )
        HudPreview.register("Wither Dragon Timer") { hudExample() }

        FishEvents.worldChange.register {
            priorityDragon = WitherDragon.NONE
            spawnRank = emptyList()
            spawnsThisRun = 0
            WitherDragon.resetAll()
            tick = 0
            false
        }

        registerPacket(ClientboundLevelParticlesPacket::class.java, ClientboundAddEntityPacket::class.java, ClientboundSetEntityDataPacket::class.java, ClientboundSetEquipmentPacket::class.java, ClientboundSoundPacket::class.java, ClientboundBlockUpdatePacket::class.java, ClientboundSectionBlocksUpdatePacket::class.java, gate = { FishSettings.witherDragonsEnabled }) { packet ->
            if (on()) try {
                when (packet) {
                    is ClientboundLevelParticlesPacket -> DragonCheck.handleSpawnPacket(packet, tick)
                    is ClientboundAddEntityPacket -> DragonCheck.dragonSpawn(packet, tick)
                    is ClientboundSetEntityDataPacket -> DragonCheck.dragonUpdate(packet, tick)
                    is ClientboundSetEquipmentPacket -> DragonCheck.dragonSprayed(packet, tick)
                    is ClientboundSoundPacket -> DragonCheck.trackArrows(packet, tick)
                    is ClientboundBlockUpdatePacket -> onBlock(packet.pos, packet.blockState)
                    is ClientboundSectionBlocksUpdatePacket -> packet.runUpdates(::onBlock)
                }
            } catch (e: Exception) { FishDiag.fail("WitherDragons.1", "dragon packet handler threw on ${packet.javaClass.simpleName}", e) }
            false
        }

        AttackEntityCallback.EVENT.register { _, level, _, entity, _ ->
            if (level.isClientSide && on()) try { DragonCheck.dragonMeleed(entity) }
            catch (e: Exception) { FishDiag.fail("WitherDragons.10", "dragon melee handler threw", e) }
            InteractionResult.PASS
        }

        ClientEntityEvents.ENTITY_UNLOAD.register { entity, _ ->
            if (on() && entity is EnderDragon) {
                try {
                    WitherDragon.byEntityId(entity.id)?.let { if (it.state == WitherDragonState.ALIVE) { it.entity = null; it.offScoreboardTicks = 0 } }
                } catch (e: Exception) { FishDiag.fail("WitherDragons.2", "dragon unload handler threw", e) }
            }
        }

        FishEvents.serverTick.register {
            tick++
            if (on()) try { serverTick() } catch (e: Exception) { FishDiag.fail("WitherDragons.3", "dragon server tick threw", e) }
            false
        }

        RenderHooks.NO_DEPTH_LINE.register { ctx, m, vc ->
            if (!on()) return@register
            try {
                renderLines(ctx, m, vc)
                renderText(ctx, m)
            } catch (e: Exception) { FishDiag.fail("WitherDragons.4", "dragon line/text render threw", e) }
        }
        RenderHooks.NO_DEPTH_FILLED.register { _, m, vc ->
            if (on()) try { renderFills(m, vc) } catch (e: Exception) { FishDiag.fail("WitherDragons.5", "dragon box fill render threw", e) }
        }
    }

    private fun onBlock(pos: BlockPos, state: BlockState) {
        if (!on() || !state.`is`(Blocks.AIR)) return
        WitherDragon.real.firstOrNull { it.bottomChin.x == pos.x && it.bottomChin.z == pos.z && it.state != WitherDragonState.DEAD }
            ?.setDead(false, tick)
    }

    private fun serverTick() {
        for (d in WitherDragon.real) {
            if (d.state == WitherDragonState.SPAWNING) {
                d.timeToSpawn--
                if (d.timeToSpawn <= -20) {
                    if (fishmod.utils.debug.FishDebug.dragonDebug) modMessage("&7${d.name} spawn timer ran out, waiting for late spawn")
                    d.setDead(true, tick)
                }
            }
            if (d.state == WitherDragonState.ALIVE && d.entity == null) {
                if (DragonCheck.isAliveOnScoreboard(d)) d.offScoreboardTicks = 0
                else if (d.offScoreboardTicks < SCOREBOARD_GRACE) d.offScoreboardTicks++
                else d.setDead(false, tick)
            }
        }
    }

    fun onDragonsSpawning(spawning: List<WitherDragon>) {
        fishmod.utils.debug.FishTrace.log("dragon") { "spawning ${spawning.map { it.name }} on=${on()} priority=${priorityDragon.name}" }
        if (!on()) return
        if (++spawnsThisRun == 3) fishmod.utils.TickScheduler.scheduleTask({ fishmod.features.dungeon.DungeonAbilities.remind("dragons") }, 20)
        val prio = priorityDragon
        if (FishSettings.witherDragonsSpawnAlert && prio != WitherDragon.NONE) {
            val subtitle = spawning.joinToString(" ") { "§${it.colorCode}${it.name}" }
            fishmod.utils.FishUtil.forceTitle(
                Component.literal("§${prio.colorCode}§l${prio.name}"),
                Component.literal(subtitle),
            )
        }
        if (FishSettings.witherDragonsSpawnSound)
            fishmod.utils.FishUtil.sendSound(net.minecraft.sounds.SoundEvents.NOTE_BLOCK_PLING.value(), 1f, 0.5f)
        if (FishSettings.witherDragonsSpawnParty && prio != WitherDragon.NONE)
            fishmod.utils.ChatQueue.enqueue("pc ${prio.name} dragon priority")
    }

    fun onDragonDead(d: WitherDragon, atTick: Long) {
        if (!FishSettings.witherDragonsEnabled || !FishSettings.witherDragonsSendStats) return
        FishDiag.check(atTick >= d.spawnedTick, "WitherDragons.7") { "${d.name} death tick $atTick before spawn ${d.spawnedTick}" }
        val stats = buildList {
            add("&7Time: &6${"%.1f".format((atTick - d.spawnedTick) / 20.0)}s")
            if (d == priorityDragon) add("&fArrows: &6${d.arrowsHit}")
            add("&bSprayed: " + (d.sprayedTick?.let { "&atrue &c${it}t" } ?: "&cfalse"))
            if (d == priorityDragon) {
                add("&dLB: &6${d.lbHits}")
                add("&5Twilight: ${tf(d.twilight)}")
            }
            add("&4Leth: ${tf(d.leth)}")
        }
        modMessage("&${d.colorCode}${d.name}: &f${stats.joinToString(" &7| ")}")
    }

    private fun tf(b: Boolean) = if (b) "&atrue" else "&cfalse"

    private fun renderLines(ctx: LevelRenderContext, m: PoseStack, vc: VertexConsumer) {
        for (d in WitherDragon.real) {
            if (FishSettings.witherDragonsSkipBox && d.state != WitherDragonState.DEAD) {
                FishDraw.renderOutline(m, vc, d.box, rgba(d.rgb, 1f))
            }
            if (FishSettings.witherDragonsAimAssist && d.state == WitherDragonState.SPAWNING) {
                aimPoint(d)?.let { FishDraw.renderOutline(m, vc, AABB(it.x - .15, it.y - .15, it.z - .15, it.x + .15, it.y + .15, it.z + .15), FishDraw.toFloats(FishSettings.witherDragonsAimColor)) }
            }
        }
        if (FishSettings.witherDragonsTracer && priorityDragon != WitherDragon.NONE && priorityDragon.state == WitherDragonState.SPAWNING) {
            FishDraw.renderLineTo(ctx, m, vc, priorityDragon.spawnPos.add(0.5, 3.5, 0.5), FishSettings.witherDragonsAimColor)
        }
    }

    private fun renderFills(m: PoseStack, vc: VertexConsumer) {
        if (!FishSettings.witherDragonsSkipBox || !FishSettings.witherDragonsBoxFill) return
        for (d in WitherDragon.real) {
            if (d.state != WitherDragonState.DEAD) FishDraw.renderFilled(m, vc, d.box, rgba(d.rgb, 0.18f))
        }
    }

    private fun renderText(ctx: LevelRenderContext, m: PoseStack) {
        for (d in WitherDragon.real) {
            if (FishSettings.witherDragonsHealth && d.state == WitherDragonState.ALIVE) {
                d.entity?.let { e ->
                    val p = EntityTools.getLerpedPos(e)
                    FishDraw.renderText(ctx, m, formatHealth(d.health),
                        Vec3(p.x, p.y + 5.0, p.z), 3.0f)
                }
            }
            if (FishSettings.witherDragonsTimerWorld && d.state == WitherDragonState.SPAWNING && d.timeToSpawn > 0) {
                FishDraw.renderText(ctx, m,
                    Component.literal("${rankTag(d)}${d.name}: ${timerText(d.timeToSpawn)}").withColor(d.rgb),
                    d.box.center, 2.5f)
            }
        }
    }

    private fun hudX(): Int {
        if (FishSettings.witherDragonsHudX >= 0) return FishSettings.witherDragonsHudX
        val mc = Minecraft.getInstance()
        val w = exampleLines().maxOf { mc.font.width(it) }
        return ((mc.window.guiScaledWidth - w * FishSettings.witherDragonsHudScale) / 2.0).toInt().coerceAtLeast(0)
    }

    @JvmStatic
    fun renderHud(ctx: GuiGraphicsExtractor, tickCounter: net.minecraft.client.DeltaTracker) {
        if (!on() || !FishSettings.witherDragonsTimerHud) return
        try { renderHudInner(ctx) } catch (e: Exception) { FishDiag.fail("WitherDragons.8", "dragon timer HUD render threw", e) }
    }

    private fun renderHudInner(ctx: GuiGraphicsExtractor) {
        val list = WitherDragon.real.filter { it.state == WitherDragonState.SPAWNING && it.timeToSpawn > 0 }
            .sortedBy { rankIndex(it) }
        if (list.isEmpty()) return
        val mc = Minecraft.getInstance()
        if (mc.player == null || mc.hudHidden) return
        val lines = list.map { hudLine(rankTag(it), it, it.timeToSpawn) }
        val sc = FishSettings.witherDragonsHudScale.toFloat()
        val w = (lines.maxOf { mc.font.width(it) }) * sc
        val x = if (FishSettings.witherDragonsHudX < 0) (mc.window.guiScaledWidth - w) / 2f else FishSettings.witherDragonsHudX.toFloat()
        ctx.pose().pushMatrix()
        ctx.pose().translate(x, FishSettings.witherDragonsHudY.toFloat())
        ctx.pose().scale(sc, sc)
        drawHudLines(ctx, mc.font, lines)
        ctx.pose().popMatrix()
    }

    private fun hudLine(tag: String, d: WitherDragon, ticks: Int) = "§${d.colorCode}$tag${d.name} §f${timerText(ticks)}"

    private fun drawHudLines(ctx: GuiGraphicsExtractor, font: net.minecraft.client.gui.Font, lines: List<String>) =
        lines.forEachIndexed { i, line -> ctx.text(font, line, 0, i * (font.lineHeight + 1), -1, true) }

    private fun exampleLines() = listOf(hudLine("1. ", WitherDragon.RED, 62), hudLine("2. ", WitherDragon.BLUE, 84))

    private fun hudExample(): HudExample {
        val font = Minecraft.getInstance().font
        val lines = exampleLines()
        return HudExample(lines.maxOf { font.width(it) }, HudPreview.textHeight(lines.size, font.lineHeight + 1)) { ctx -> drawHudLines(ctx, font, lines) }
    }

    private fun rankIndex(d: WitherDragon): Int = spawnRank.indexOf(d).let { if (it < 0) Int.MAX_VALUE else it }

    private fun rankTag(d: WitherDragon): String {
        val i = spawnRank.indexOf(d)
        return if (i < 0 || spawnRank.size < 2) "" else "${i + 1}. "
    }

    private fun rgba(rgb: Int, a: Float) = floatArrayOf(((rgb shr 16) and 0xFF) / 255f, ((rgb shr 8) and 0xFF) / 255f, (rgb and 0xFF) / 255f, a)

    private fun timerText(t: Int): String = when (FishSettings.witherDragonsTimerStyle) {
        0 -> "${t * 50}ms"
        1 -> fishmod.utils.Fmt.f1(t / 20.0) + "s"
        2 -> "${t}t"
        else -> { FishDiag.fail("WitherDragons.9", "unknown dragon timer style ${FishSettings.witherDragonsTimerStyle}"); "${t}t" }
    }

    private fun formatHealth(h: Float): Component {
        val c = when {
            h >= 750_000_000 -> 0x55FF55; h >= 500_000_000 -> 0xFFFF55; h >= 250_000_000 -> 0xFFAA00; else -> 0xFF5555
        }
        val s = when {
            h >= 1_000_000_000 -> { val b = h / 1_000_000_000; if (b > 1) fishmod.utils.Fmt.f1(b.toDouble()) + "b" else "${b.toInt()}b" }
            h >= 1_000_000 -> "${(h / 1_000_000).toInt()}m"
            h >= 1_000 -> "${(h / 1_000).toInt()}k"
            else -> "${h.toInt()}"
        }
        return Component.literal(s).withColor(c)
    }

    private fun aimPoint(d: WitherDragon): Vec3? {
        val p = Minecraft.getInstance().player ?: return null
        val target = d.spawnPos.add(0.5, 3.5, 0.5)
        val distSq = target.distanceToSqr(p.eyePosition)
        var dist = 0.0; var speed = 3.0; var yVel = 0.0; var drop = 0.0
        repeat(160) {
            dist += speed; speed *= 0.99
            drop += yVel; yVel -= 0.05; yVel *= 0.99
            if (dist * dist >= distSq) return target.subtract(0.0, drop, 0.0)
        }
        return null
    }
}
