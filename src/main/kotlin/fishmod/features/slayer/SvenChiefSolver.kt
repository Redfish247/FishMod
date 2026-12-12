package fishmod.features.slayer

import fishmod.compat.cam
import fishmod.features.slayer.EndAlertSettings as S
import fishmod.utils.config.values.FishSettings
import fishmod.utils.data.EntityTools
import fishmod.utils.debug.FishDebug
import fishmod.utils.debug.FishDiag
import fishmod.utils.events.FishEvents
import fishmod.utils.rendering.FishDraw
import fishmod.utils.rendering.RenderHooks
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents
import net.minecraft.client.Minecraft
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.Mob
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.phys.Vec3

// idea from CaribouStonks
object SvenChiefSolver {
    private val CHIEFS = listOf("Warrior Wolf", "Ranger Wolf", "Howling Wolf", "Explosive Wolf")

    private class Chief(val e: Mob, val kind: String, val stands: List<Entity>) { var score = 0.0 }

    private val chiefs = HashMap<Int, Chief>()
    private var possessing = false
    private var current: Chief? = null
    @Volatile private var target: LivingEntity? = null
    private var tick = 0
    private var lastDiag = ""

    fun init() {
        FishEvents.worldChange.register { reset(); false }
        ClientTickEvents.END_CLIENT_TICK.register { mc -> FishDiag.guard("SvenChiefSolver.1", "sven chief tick failed") { onTick(mc) } }
        FishEvents.gateParticle { possessing && active() }
        FishEvents.particle.register { p ->
            FishDiag.guard("SvenChiefSolver.2", "sven soul particle failed") {
                if (possessing && active() && p.particle.type === ParticleTypes.SOUL && p.count == 2) nearest(Vec3(p.x, p.y - 0.5, p.z), 4.0, true)?.let { it.score += 4.0 }
            }
            false
        }
        RenderHooks.GIZMO.register { _ -> FishDiag.guard("SvenChiefSolver.3", "sven chief render failed") { render() } }
    }

    private fun active() = FishSettings.slayerQolEnabled && S.svenChiefSolver && SlayerManager.type == SlayerType.SVEN && SlayerManager.tier == 5

    private fun reset() { chiefs.clear(); current = null; target = null; possessing = false }

    private fun onTick(mc: Minecraft) {
        if (!active()) { if (chiefs.isNotEmpty() || target != null || possessing) reset(); return }
        val boss = SlayerManager.bossEntity
        val diag = fishmod.utils.DevOnly.isDev()
        if (++tick % 40 == 0 && diag && (boss == null || chiefs.isEmpty())) diagStands(mc, boss)
        if (boss == null) { target = null; return }
        if (tick % 5 == 0) findChiefs(mc, boss)
        if (boss.isInvisible != possessing) {
            possessing = boss.isInvisible; current = null
            if (diag) FishDebug.LOGGER.info("[SvenDiag] possessing=$possessing glow=${boss.isCurrentlyGlowing} chiefs=${chiefs.size} stand=${SlayerBossDetector.myBossStand?.customName?.string}")
        }
        chiefs.values.removeIf { !it.e.isAlive || it.e.isRemoved }
        for (c in chiefs.values) c.score = if (possessing) c.score * 0.9 else 0.0
        if (!possessing) { target = boss; return }
        val anchor = SlayerBossDetector.myBossStand?.takeIf { !it.isRemoved }?.position() ?: boss.position()
        nearest(anchor, 2.25, false)?.let { it.score += 1.5 }
        current = pick()
        target = current?.e
        if (tick % 40 == 0 && diag) FishDebug.LOGGER.info("[SvenDiag] possessing target=${current?.kind} chiefs=" +
            chiefs.values.joinToString(",") { "${it.kind}:${"%.1f".format(it.score)}hp${it.e.health}glow${it.e.isCurrentlyGlowing}" })
    }

    fun isChief(e: Entity) = chiefs[e.id]?.e === e

    fun hideChief(e: Entity): Boolean {
        val t = target
        if (possessing && t == null) return false
        for (c in chiefs.values) if (c.e !== t && (c.e === e || c.stands.any { it === e })) return true
        return false
    }

    private fun stunned(c: Chief) = c.e.health <= 1f

    private fun nearest(at: Vec3, maxSqr: Double, withY: Boolean): Chief? {
        var best: Chief? = null
        var bd = maxSqr
        for (c in chiefs.values) {
            if (stunned(c)) continue
            val dx = c.e.x - at.x; val dz = c.e.z - at.z; val dy = if (withY) c.e.y - at.y else 0.0
            val d = dx * dx + dy * dy + dz * dz
            if (d <= bd) { bd = d; best = c }
        }
        return best
    }

    private fun pick(): Chief? {
        val cur = current?.takeIf { it.e.isAlive && !stunned(it) }
        val best = chiefs.values.filter { !stunned(it) && it.score > 3.0 }.maxByOrNull { it.score } ?: return cur
        return if (cur != null && best !== cur && best.score < cur.score + 2.0) cur else best
    }

    private fun findChiefs(mc: Minecraft, boss: LivingEntity) {
        val level = mc.level ?: return
        val me = mc.player ?: return
        val myName = me.name.string
        for (s in level.entitiesForRendering()) {
            if (s !is ArmorStand || s.distanceToSqr(me) > 40.0 * 40.0) continue
            val name = s.customName?.string ?: continue
            val kind = CHIEFS.firstOrNull { name.contains(it) } ?: continue
            if (chiefs.values.any { it.kind == kind }) continue
            val owner = level.getEntities(s, s.boundingBox.inflate(0.1, 1.5, 0.1)) { it is ArmorStand && it.customName?.string?.contains(myName) == true }
            if (owner.isEmpty()) continue
            val body = level.getEntities(s, s.boundingBox.inflate(0.0, 1.5, 0.0)) { it is Mob && it.isAlive && it !== boss && !chiefs.containsKey(it.id) }
                .minByOrNull { it.distanceToSqr(s) } as? Mob ?: continue
            chiefs[body.id] = Chief(body, kind, owner + s)
            if (fishmod.utils.DevOnly.isDev()) FishDebug.LOGGER.info("[SvenDiag] chief $kind -> ${body.type.descriptionId} id=${body.id} stand='$name'")
        }
    }

    private fun diagStands(mc: Minecraft, boss: LivingEntity?) {
        val me = mc.player ?: return
        val names = (mc.level ?: return).entitiesForRendering().filter { it is ArmorStand && it.distanceToSqr(me) < 30.0 * 30.0 }
            .mapNotNull { it.customName?.string }.filter { it.contains("Wolf") || it.contains("Packmaster") || it.contains("Soul") || it.contains("SLAYER BOSS") }
        val line = "[SvenDiag] state=${SlayerManager.state} tier=${SlayerManager.tier} boss=${boss?.type?.descriptionId} invis=${boss?.isInvisible} stands=" + names.take(12).joinToString(" | ")
        if (line != lastDiag) { lastDiag = line; FishDebug.LOGGER.info(line) }
    }

    private fun render() {
        val t = target ?: return
        if (!t.isAlive || !active()) return
        val c = S.svenChiefColor or 0xFF000000.toInt()
        val p = EntityTools.getLerpedPos(t)
        FishDraw.gizmoBox(t.boundingBox.move(p.x - t.x, p.y - t.y, p.z - t.z).inflate(0.1), (0x30 shl 24) or (c and 0xFFFFFF), c, true)
        val cam = Minecraft.getInstance().cam
        FishDraw.gizmoLine(cam.position().add(FishDraw.lookDir()), p.add(0.0, t.bbHeight / 2.0, 0.0), c, 2f, true)
    }
}
