package fishmod.features.slayer

import fishmod.features.slayer.EndAlertSettings as S
import fishmod.utils.FishUtil
import fishmod.utils.TextStrip
import net.minecraft.client.Minecraft
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.item.Items
import net.minecraft.world.phys.AABB
import fishmod.utils.debug.FishDiag
import fishmod.utils.debug.FishDebug
import fishmod.utils.events.FishEvents
import fishmod.utils.events.chatPlain
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents
import net.minecraft.network.chat.Component
import net.minecraft.world.phys.Vec3
import fishmod.utils.rendering.FishDraw
import fishmod.utils.rendering.RenderHooks

object SlayerExtras {

    // from SkyHanni (SlayerApi: cocoons burst after 5s)
    private const val COCOON_MS = 6_000L
    private val COCOON_RE = Regex("CAUGHT! You cocooned (?:an? )?(.+?)!")
    // from SkyHanni (SummoningMobManager)
    private val RECALL = Regex("^The Seraph recalled your (\\d+) summoned allies!$")

    private class Cocoon(val label: String, val start: Long, var id: Int, var pos: Vec3, val lift: Double)
    private val cocoons = ArrayList<Cocoon>()
    private var slayerCocoon: Cocoon? = null
    private class Pending(val name: String, val at: Long)
    private val pendingCatch = ArrayList<Pending>()

    fun init() {
        FishEvents.chat.register { text ->
            if (S.summonsRecallAlert) {
                RECALL.find(text.chatPlain.trim())?.let { m -> title("§c§lSUMMONS RECALLED", "§7Seraph took §f${m.groupValues[1]}§7 allies", 2000) }
            }
            false
        }
        FishEvents.chat.register { c ->
            if (S.cocoonTimer) COCOON_RE.find(c.chatPlain)?.let { pendingCatch.add(Pending(it.groupValues[1], System.currentTimeMillis())) }
            false
        }
        FishEvents.worldChange.register { cocoons.clear(); pendingCatch.clear(); slayerCocoon = null; false }
        ClientTickEvents.END_CLIENT_TICK.register { FishDiag.guard("SlayerExtras.3", "cocoon scan threw") { onTick() } }
        RenderHooks.GIZMO.register { _ ->
            try { renderCocoon() } catch (e: Exception) { FishDiag.fail("SlayerExtras.2", "cocoon timer render failed", e) }
        }
    }

    private var standTick = 0

    private fun onTick() {
        val now = System.currentTimeMillis()
        if (!S.cocoonTimer) { cocoons.clear(); pendingCatch.clear(); slayerCocoon = null; return }
        val mc = Minecraft.getInstance()
        val level = mc.level ?: return
        val pl = mc.player ?: return
        cocoons.removeIf { now - it.start > COCOON_MS }

        if (SlayerManager.state == SlayerManager.State.COCOONED) {
            if (slayerCocoon == null) {
                val name = SlayerManager.type?.displayName ?: "Slayer Boss"
                val boss = SlayerManager.bossEntity ?: (if (++standTick % 5 == 0) findStand(level, pl.position(), name) else null)
                val latched = SlayerManager.cocoonLatchedAt.takeIf { it > 0L } ?: now
                if (boss != null && now - latched <= COCOON_MS) {
                    val c = if (boss is LivingEntity) Cocoon(name, latched, boss.id, boss.position(), boss.bbHeight + 0.6)
                        else Cocoon(name, latched, boss.id, boss.position(), 0.9)
                    slayerCocoon = c
                    cocoons.add(c)
                    FishDebug.LOGGER.debug("[Cocoon] slayer cocoon overlay bound id={} name={}", boss.id, name)
                }
            }
        } else slayerCocoon = null

        pendingCatch.removeIf { p ->
            (now - p.at > 3000).also { if (it) FishDebug.LOGGER.debug("[Cocoon] no egg found for cocooned catch '{}'", p.name) }
        }
        if (pendingCatch.isNotEmpty()) {
            val it = pendingCatch.iterator()
            while (it.hasNext()) {
                val p = it.next()
                val egg = findEgg(level, pl.position()) ?: continue
                cocoons.add(Cocoon(p.name, p.at + 200, egg.id, egg.position(), 1.0))
                it.remove()
            }
        }
        cocoons.removeIf { c ->
            val e = level.getEntity(c.id)
            if (e == null || e.isRemoved) { if (c === slayerCocoon && now - c.start > 500) return@removeIf true } else c.pos = e.position()
            false
        }
    }

    private fun findEgg(level: net.minecraft.client.multiplayer.ClientLevel, at: Vec3): Entity? =
        level.getEntitiesOfClass(ArmorStand::class.java, AABB.ofSize(at, 40.0, 40.0, 40.0))
            .filter { s -> s.isSmall && !s.isCustomNameVisible && s.getItemBySlot(EquipmentSlot.HEAD).`is`(Items.PLAYER_HEAD)
                && cocoons.none { c -> c.pos.distanceToSqr(s.position()) < 4.0 } }
            .minByOrNull { s -> s.position().distanceToSqr(at) }
            ?.let { s -> level.getEntitiesOfClass(ArmorStand::class.java, AABB.ofSize(s.position(), 1.0, 3.0, 1.0)).filter { it.isSmall }.maxByOrNull { it.y } ?: s }

    private fun findStand(level: net.minecraft.client.multiplayer.ClientLevel, from: Vec3, name: String, needHealth: Boolean = false): Entity? {
        var best: Entity? = null
        var bestD = Double.MAX_VALUE
        for (s in level.getEntitiesOfClass(ArmorStand::class.java, AABB.ofSize(from, 80.0, 80.0, 80.0))) {
            if (!s.isCustomNameVisible) continue
            val plain = s.customName?.let { TextStrip.plain(it.string) } ?: continue
            if (!plain.contains(name)) continue
            if (needHealth && plain.indexOf('❤') < 0) continue
            if (cocoons.any { c -> c.id == s.id }) continue
            val d = s.position().distanceToSqr(from)
            if (d < bestD) { bestD = d; best = s }
        }
        return best
    }

    private fun renderCocoon() {
        if (!S.cocoonTimer || cocoons.isEmpty()) return
        val now = System.currentTimeMillis()
        for (c in cocoons) {
            val left = ((COCOON_MS - (now - c.start)) / 1000.0).coerceAtMost(COCOON_MS / 1000.0)
            if (left < 0) continue
            FishDraw.gizmoText(Component.literal("§f" + c.label + " §e" + String.format("%.1f", left) + "s"),
                Vec3(c.pos.x, c.pos.y + c.lift, c.pos.z), 1.0f, -0x1, true)
        }
    }

    private fun title(main: String, sub: String, ms: Int) {
        try {
            FishUtil.forceTitle(Component.literal(main), Component.literal(sub), ms)
        } catch (e: Exception) {
            FishDiag.fail("SlayerExtras.1", "slayer extras title failed", e)
        }
    }
}
