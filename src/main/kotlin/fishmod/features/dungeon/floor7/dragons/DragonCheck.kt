package fishmod.features.dungeon.floor7.dragons

import fishmod.compat.limiterOverridden
import fishmod.compat.speed
import fishmod.features.hud.fishmodCustomDataTag
import fishmod.utils.data.ItemTools
import net.minecraft.client.Minecraft
import net.minecraft.world.entity.Entity
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket
import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket
import net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket
import net.minecraft.network.protocol.game.ClientboundSetEquipmentPacket
import net.minecraft.network.protocol.game.ClientboundSoundPacket
import net.minecraft.sounds.SoundEvents
import net.minecraft.core.particles.ParticleTypes
import fishmod.compat.ET
import net.minecraft.world.entity.boss.enderdragon.EnderDragon
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.item.Items
import net.minecraft.world.phys.Vec3
import net.minecraft.world.scores.DisplaySlot
import net.minecraft.world.scores.PlayerTeam
import fishmod.utils.debug.FishDiag

object DragonCheck {

    private val HEALTH_TOKEN = Regex("\\d+(?:\\.\\d+)?[bBmMkK]?")
    private const val HEALTH_DATA_ID = 9

    fun handleSpawnPacket(p: ClientboundLevelParticlesPacket, tick: Long) {
        if (p.particle.type !== ParticleTypes.FLAME) return
        if (p.x % 1.0 != 0.0 || p.z % 1.0 != 0.0) return
        if (p.count != 20 || p.y != 19.0 || p.speed != 0f || !p.limiterOverridden) return
        if (p.xDist != 2f || p.yDist != 3f || p.zDist != 2f) return

        val spawning = mutableListOf<WitherDragon>()
        var anyNew = false
        for (d in WitherDragon.real) {
            if (d.state == WitherDragonState.SPAWNING) { spawning.add(d); continue }
            if (p.x in d.xRange && p.z in d.zRange) {
                d.state = WitherDragonState.SPAWNING
                d.timeToSpawn = 100
                d.spawnedTick = tick
                spawning.add(d)
                anyNew = true
            }
        }
        if (fishmod.utils.debug.FishDebug.dragonDebug && !anyNew && WitherDragon.real.none { (p.x in it.xRange && p.z in it.zRange) || (p.x in it.box.minX..it.box.maxX && p.z in it.box.minZ..it.box.maxZ) }) fishmod.utils.debug.FishDebug.LOGGER.debug("[DragonCheck] spawn particle at unknown spot {},{}", p.x, p.z)
        if (spawning.isNotEmpty()) {
            WitherDragons.priorityDragon = DragonPriority.findPriority(spawning)
            WitherDragons.spawnRank = spawning.sortedBy { it.timeToSpawn }
            if (anyNew) WitherDragons.onDragonsSpawning(spawning)
        }
    }

    fun dragonSpawn(p: ClientboundAddEntityPacket, tick: Long) {
        if (p.type != ET.ENDER_DRAGON) return
        val v = Vec3(p.x, p.y, p.z)
        val inBox = WitherDragon.real.firstOrNull {
            it.state == WitherDragonState.SPAWNING &&
                v.x in it.box.minX..it.box.maxX && v.z in it.box.minZ..it.box.maxZ
        }
        fishmod.utils.debug.FishTrace.log("dragon") { "dragonSpawn id=${p.id} pos=$v matchedSpawning=${inBox?.name ?: "none"} states=${WitherDragon.real.map { "${it.name}:${it.state}" }}" }
        if (fishmod.utils.debug.FishDebug.dragonDebug) {
            modMessage("&7dragonSpawn id=${p.id} pos=${v} matched=${inBox?.name ?: "none"}")
        }
        if (inBox != null) { inBox.setAlive(p.id, tick); return }
        val late = WitherDragon.real.firstOrNull {
            it.state == WitherDragonState.DEAD &&
                v.x in it.box.minX..it.box.maxX && v.z in it.box.minZ..it.box.maxZ
        }
        if (late != null) {
            if (isAliveOnScoreboard(late)) late.setAlive(p.id, tick)
            else if (fishmod.utils.debug.FishDebug.dragonDebug) modMessage("&7dragonSpawn id=${p.id} ignored: ${late.name} not on scoreboard")
            return
        }
        val alive = WitherDragon.real.firstOrNull {
            it.state == WitherDragonState.ALIVE && v.x in it.box.minX..it.box.maxX && v.z in it.box.minZ..it.box.maxZ
        }
        if (alive != null) { alive.entityId = p.id; alive.entity = null; return }
        if (fishmod.utils.debug.FishDebug.dragonDebug) modMessage("&7dragonSpawn id=${p.id} ignored: no dragon expected at $v (states=${WitherDragon.real.map { it.state }})")
    }

    fun dragonUpdate(p: ClientboundSetEntityDataPacket, tick: Long) {
        val d = WitherDragon.byEntityId(p.id()) ?: return
        if (d.entity == null || d.entity?.isAlive != true) {
            d.entity = Minecraft.getInstance().level?.getEntity(p.id()) as? EnderDragon
            if (fishmod.utils.debug.FishDebug.dragonDebug) {
                modMessage("&7dragonUpdate ${d.name} resolved entity=${d.entity != null}")
            }
        }
        val hpRaw = p.packedItems().firstOrNull { it.id() == HEALTH_DATA_ID }?.value
        val hp = hpRaw as? Float
        if (hpRaw != null && hp == null) FishDiag.fail("DragonCheck.3", "dragon health data id $HEALTH_DATA_ID is ${hpRaw.javaClass.simpleName}, not Float")
        if (fishmod.utils.debug.FishDebug.dragonDebug) {
            modMessage("&7dragonUpdate ${d.name} ids=${p.packedItems().map { it.id() }} hp=${hp ?: "none"}")
        }
        if (hp == null) return
        fishmod.utils.debug.FishTrace.change("dragon", "hp-${d.name}") { "hp=${"%.0f".format(hp)}" }
        d.health = hp
        if (hp <= 0f && d.state != WitherDragonState.DEAD) d.setDead(false, tick)
    }

    fun dragonSprayed(p: ClientboundSetEquipmentPacket, tick: Long) {
        if (p.slots.none { it.second.item === Items.PACKED_ICE }) return
        val stand = Minecraft.getInstance().level?.getEntity(p.entity) as? ArmorStand ?: return
        for (d in WitherDragon.real) {
            val e = d.entity ?: continue
            if (d.sprayedTick != null || d.state != WitherDragonState.ALIVE || stand.distanceTo(e) > 8.0) continue
            d.sprayedTick = tick - d.spawnedTick
            FishDiag.check(tick >= d.spawnedTick, "DragonCheck.4") { "${d.name} sprayed before it spawned (tick=$tick spawned=${d.spawnedTick})" }
        }
    }

    fun trackArrows(p: ClientboundSoundPacket, tick: Long) {
        if (p.sound.value().location != SoundEvents.ARROW_HIT_PLAYER.location) return
        val d = WitherDragons.priorityDragon
        if (d == WitherDragon.NONE || d.state != WitherDragonState.ALIVE) return
        if (tick - d.spawnedTick <= d.skipKillTime) d.arrowsHit++
        val player = Minecraft.getInstance().player ?: return
        if (ItemTools.getId(player.mainHandItem) == "LAST_BREATH") d.lbHits++
        if (!d.twilight) {
            val inv = player.inventory
            d.twilight = (0 until inv.containerSize).any { ItemTools.getId(inv.getItem(it)) == "TWILIGHT_ARROW_POISON" }
        }
    }

    fun dragonMeleed(entity: Entity) {
        val d = WitherDragon.real.firstOrNull { dr ->
            dr.state == WitherDragonState.ALIVE && dr.entityId?.let { entity.id - it in 0..8 } == true
        } ?: return
        val held = Minecraft.getInstance().player?.mainHandItem ?: return
        val ench = held.fishmodCustomDataTag()?.getCompound("enchantments")?.orElse(null)
        if (fishmod.utils.debug.FishDebug.dragonDebug) modMessage("&7melee ${d.name} held=${ItemTools.getId(held)} ench=${ench?.keySet()}")
        if (ench?.contains("lethality") == true) d.leth = true
    }

    fun isAliveOnScoreboard(d: WitherDragon): Boolean = try { isAliveOnScoreboardInner(d) } catch (e: Exception) {
        FishDiag.fail("DragonCheck.5", "scoreboard dragon check threw for ${d.name}", e); true
    }

    private fun isAliveOnScoreboardInner(d: WitherDragon): Boolean {
        val sidebar = fishmod.utils.SidebarCache.entries
        if (sidebar.isEmpty()) return true
        for (e in sidebar) if (lineShowsAlive(e.plain, d.displayName)) return true
        return false
    }

    internal fun lineShowsAlive(line: String, name: String): Boolean =
        line.contains(name, ignoreCase = true) && HEALTH_TOKEN.find(line)?.value != "0"
}
