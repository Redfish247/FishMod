package fishmod.features.diana

import fishmod.utils.debug.FishDiag
import fishmod.utils.events.FishEvents
import fishmod.utils.rendering.FishDraw
import fishmod.utils.rendering.RenderHooks
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents
import net.minecraft.client.Minecraft
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.entity.player.Player

object MythosHitbox {

    private var mobs: List<Entity> = emptyList()
    private var tick = 0

    @JvmStatic
    fun init() {
        FishEvents.worldChange.register { mobs = emptyList(); false }
        ClientTickEvents.END_CLIENT_TICK.register {
            try { scan() } catch (e: Exception) { FishDiag.fail("MythosHitbox.1", "mythos hitbox scan threw", e) }
        }
        RenderHooks.GIZMO.register { _ ->
            try { render() } catch (e: Exception) { FishDiag.fail("MythosHitbox.2", "mythos hitbox render threw (mobs=${mobs.size})", e) }
        }
    }

    private fun active() = DianaSettings.dianaMythosHitbox && Diana.inHub()

    private fun scan() {
        if (!active()) { mobs = emptyList(); return }
        if (++tick % 5 != 0) return
        val mc = Minecraft.getInstance()
        val level = mc.level ?: return
        val found = ArrayList<Entity>()
        for (stand in level.entitiesForRendering()) {
            if (stand !is ArmorStand) continue
            val name = stand.customName?.string ?: continue
            if (!RareMobs.isMythos(name)) continue
            level.getEntities(stand, stand.boundingBox.inflate(1.0, 3.0, 1.0)) { e ->
                e !== mc.player && e is LivingEntity && e !is ArmorStand && e.isAlive && !e.isInvisible
                    && !(e is Player && e.uuid.version() == 4)
            }.minByOrNull { it.distanceToSqr(stand) }?.let(found::add)
        }
        mobs = found
    }

    private fun render() {
        if (!active()) return
        val color = DianaSettings.dianaColorHitbox
        val fill = if (DianaSettings.dianaHitboxFilled) DianaSettings.dianaColorHitboxFill else 0
        for (mob in mobs) if (mob.isAlive) FishDraw.gizmoBox(mob.boundingBox, fill, color)
    }
}
