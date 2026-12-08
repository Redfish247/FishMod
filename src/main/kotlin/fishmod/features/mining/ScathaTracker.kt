package fishmod.features.mining

import fishmod.features.hud.fishmodCustomDataTag
import fishmod.utils.events.FishEvents
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents
import net.minecraft.client.Minecraft
import net.minecraft.world.entity.decoration.ArmorStand
import fishmod.features.mining.MiningSettings as S

// idea from Scatha-Pro
object ScathaTracker {
    private const val COOLDOWN_MS = 30_000L
    private const val LIFETIME_MS = 30_000L
    private val TIERS = listOf("RARE", "EPIC", "LEGENDARY")

    private class Worm(val scatha: Boolean, val spawnMs: Long)
    private val alive = HashMap<Int, Worm>()

    private var worms = 0
    private var scathas = 0
    private var sinceScatha = 0
    private val pets = IntArray(3)
    private var cooldownStart = 0L
    private var lastScathaKill = 0L
    private var petCounts: IntArray? = null
    private var tick = 0

    fun reset() { worms = 0; scathas = 0; sinceScatha = 0; pets.fill(0) }

    fun init() {
        FishEvents.worldChange.register { alive.clear(); cooldownStart = 0; petCounts = null; false }
        ClientTickEvents.END_CLIENT_TICK.register(ClientTickEvents.EndTick {
            if (!S.scathaTracker || !Mining.inHollows()) return@EndTick
            if (tick++ % 4 == 0) scan()
            if (tick % 20 == 0) scanPets()
        })
        MiningHuds.reg("Scatha Tracker", "mining_scatha", 130, 70,
            { S.scathaX }, { S.scathaX = it }, { S.scathaY }, { S.scathaY = it },
            { S.scathaScale }, { S.scathaScale = it },
            { S.scathaTracker && Mining.inHollows() }, { S.scathaTracker },
            example = { listOf("§6Scatha", "§7Next spawn: §a12s", "§7Worms: §e84", "§7Scathas: §c9", "§7Since Scatha: §e3", "§7Pets: §91 §50 §60") }, lines = ::lines)
        fishmod.features.FishHudEditor.onlyWhen("Scatha Tracker") { Mining.inHollows() }
    }

    private fun scan() {
        val mc = Minecraft.getInstance()
        val level = mc.level ?: return
        val p = mc.player ?: return
        val now = System.currentTimeMillis()
        val seen = HashSet<Int>()
        for (s in level.getEntitiesOfClass(ArmorStand::class.java, p.boundingBox.inflate(40.0))) {
            val name = s.customName?.string ?: continue
            if (name.indexOf('❤') < 0) continue
            val scatha = name.contains(" Scatha ")
            if (!scatha && !name.contains(" Stoneworm ")) continue
            seen.add(s.id)
            if (s.id in alive) continue
            alive[s.id] = Worm(scatha, now)
            if (now - cooldownStart > 2_000) cooldownStart = now
            if (S.scathaAlert) Mining.title(if (scatha) "§c§lScatha!" else "§eWorm", "", 1500, true)
        }
        val it = alive.entries.iterator()
        while (it.hasNext()) {
            val (id, w) = it.next()
            if (id in seen) continue
            it.remove()
            if (now - w.spawnMs >= LIFETIME_MS - 1_000 || level.getEntity(id) != null) continue
            worms++
            if (w.scatha) { scathas++; sinceScatha = 0; lastScathaKill = now } else sinceScatha++
        }
    }

    private fun scanPets() {
        val p = Minecraft.getInstance().player ?: return
        val now = IntArray(3)
        for (i in 0 until p.inventory.containerSize) {
            val raw = p.inventory.getItem(i).fishmodCustomDataTag()?.getString("petInfo")?.orElse("") ?: continue
            if (raw.isEmpty()) continue
            val o = try { com.google.gson.JsonParser.parseString(raw).asJsonObject } catch (e: Exception) { continue }
            if (o.get("type")?.asString != "SCATHA") continue
            val t = TIERS.indexOf(o.get("tier")?.asString)
            if (t >= 0) now[t]++
        }
        val before = petCounts
        petCounts = now
        if (before == null || System.currentTimeMillis() - lastScathaKill > 10_000) return
        for (t in 2 downTo 0) if (now[t] > before[t]) {
            pets[t]++
            if (S.scathaAlert) Mining.title(listOf("§9", "§5", "§6")[t] + "§lSCATHA PET!", "§f" + TIERS[t].lowercase().replaceFirstChar { c -> c.uppercase() }, 4000, true)
            return
        }
    }

    private fun lines(): List<String> {
        val left = COOLDOWN_MS - (System.currentTimeMillis() - cooldownStart)
        val next = if (cooldownStart == 0L || left <= 0) "§aready" else "§c${left / 1000 + 1}s"
        return listOf("§6Scatha", "§7Next spawn: $next", "§7Worms: §e$worms", "§7Scathas: §c$scathas",
            "§7Since Scatha: §e$sinceScatha", "§7Pets: §9${pets[0]} §5${pets[1]} §6${pets[2]}")
    }
}
