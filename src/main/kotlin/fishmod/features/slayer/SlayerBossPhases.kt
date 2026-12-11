package fishmod.features.slayer
import fishmod.utils.events.chatPlain
import fishmod.compat.hudHidden

import fishmod.utils.FishConstants
import fishmod.utils.SkyblockLocation
import fishmod.utils.FishUtil
import fishmod.utils.config.values.FishSettings
import fishmod.utils.data.EntityTools
import fishmod.utils.data.Roman
import fishmod.utils.debug.FishDiag
import fishmod.utils.events.FishEvents
import fishmod.utils.rendering.FishDraw
import fishmod.utils.rendering.RenderHooks
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents
import net.minecraft.client.Minecraft
import net.minecraft.client.player.AbstractClientPlayer
import net.minecraft.network.chat.Component
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.LivingEntity
import net.fabricmc.fabric.api.event.player.AttackEntityCallback
import net.minecraft.world.InteractionResult
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.phys.Vec3

// FishMod's take on SkyHanni's damage-indicator phase text and invuln-latch behaviour.
object SlayerBossPhases {

    private const val LASER_SECONDS = 8.2
    private const val MANIA_SECONDS = 26.0
    private const val BEACON_SECONDS = 5.0
    private const val TITLE_COOLDOWN_MS = 4_000L

    private val HITS = Regex("(\\d+)\\s+[Hh]its?")
    private val FIRE_PILLAR = Regex("([\\d.]+)s\\b.*?hits?", RegexOption.IGNORE_CASE)
    private val EGG_SAC = Regex("^\\d+s \\d+/\\d+$")
    private val TWINCLAWS = Regex("TWINCLAWS.*?([\\d.]+)s", RegexOption.IGNORE_CASE)
    private val NAMETAG_CUR_MAX = Regex("([\\d,.]+)\\s*([kKmMbB])?\\s*/\\s*([\\d,.]+)\\s*([kKmMbB])?\\s*❤")
    private val RIFT_NAMES = setOf("Bloodfiend")
    private val NAMETAG_HP = Regex("([\\d,.]+)\\s*([kKmMbB])?\\s*❤")
    private val TIER_BEFORE_HP = Regex("\\s([IVX]+)\\s+[\\d,.]+\\s*[kKmMbB]?\\s*/")
    private val HELLION_HITS = Regex("\\u2668\\s*(\\d+)")
    private const val HATCHLINGS_LINE = "You need to kill the Broodfather's hatchlings before it can be damaged again!"

    private const val SCAN_INTERVAL_TICKS = 5
    private var scanCounter = 0

    @Volatile private var show = false
    @Volatile private var line1 = ""
    @Volatile private var line2 = ""
    @Volatile private var ax = 0.0
    @Volatile private var ay = 0.0
    @Volatile private var az = 0.0
    @Volatile private var hiddenStands: Set<Int> = emptySet()
    // boss entity id -> time of my last hit, for the "Bosses You Hit" labels
    private val hitAt = HashMap<Int, Long>()
    private class HitLabel(val e: LivingEntity, val text: String)
    @Volatile private var hitLabels: List<HitLabel> = emptyList()
    private const val HIT_FORGET_MS = 30_000L
    @Volatile private var anchor: LivingEntity? = null
    @Volatile private var maniaEndNanos = 0L

    private var hatchlingsActive = false
    private var hatchlingsAnchor: Vec3? = null

    private var beaconSeenNanos = 0L
    private var beaconLastSeenMs = 0L

    private var hpBossId = 0
    private var hpMaxSeen = 0.0
    private var lastHp = 0.0

    private var lastHpFrac = 1.0

    private var steakTitleFired = false

    private val titleAt = HashMap<String, Long>()

    @JvmStatic fun enabled(): Boolean = FishSettings.slayerPhaseEnabled

    @JvmStatic
    fun init() {
        ClientTickEvents.END_CLIENT_TICK.register(ClientTickEvents.EndTick {
            try {
                tick()
            } catch (e: Exception) {
                FishDiag.fail("SlayerBossPhases.1", "boss phase tick failed (type=${SlayerManager.type}, tier=${SlayerManager.tier})", e)
            }
        })
        FishEvents.chat.register { text ->
            if (enabled()) {
                try {
                    onChat(text.chatPlain.trim())
                } catch (e: Exception) {
                    FishDiag.fail("SlayerBossPhases.2", "boss phase chat handler failed", e)
                }
            }
            false
        }
        FishEvents.worldChange.register { hardReset(); false }
        AttackEntityCallback.EVENT.register { _, _, _, entity, _ ->
            if (enabled() && FishSettings.slayerPhaseHitBosses && entity is LivingEntity && entity !is ArmorStand) {
                hitAt[entity.id] = System.currentTimeMillis()
                if (hitAt.size > 32) hitAt.entries.minByOrNull { it.value }?.let { hitAt.remove(it.key) }
            }
            InteractionResult.PASS
        }
        RenderHooks.GIZMO.register { _ ->
            try {
                render()
            } catch (e: Exception) {
                FishDiag.fail("SlayerBossPhases.3", "boss phase render failed ('$line1' / '$line2')", e)
            }
        }
    }

    private fun hardReset() {
        show = false; line1 = ""; line2 = ""
        hatchlingsActive = false; hatchlingsAnchor = null
        beaconSeenNanos = 0L; beaconLastSeenMs = 0L
        lastHpFrac = 1.0
        steakTitleFired = false
        hpBossId = 0; hpMaxSeen = 0.0
        hiddenStands = emptySet(); hitLabels = emptyList(); hitAt.clear()
        anchor = null; maniaEndNanos = 0L
        titleAt.clear()
        scanCounter = 0
    }

    private fun onChat(s: String) {
        if (s == HATCHLINGS_LINE) {
            hatchlingsActive = true
            hatchlingsAnchor = SlayerManager.bossEntity?.position()
        }
    }

    private fun tick() {
        if (!enabled()) { show = false; line1 = ""; line2 = ""; hiddenStands = emptySet(); hitLabels = emptyList(); return }
        val mc = Minecraft.getInstance()
        if (mc.player == null || mc.level == null || mc.hudHidden || !SkyblockLocation.inSkyblock()) {
            show = false; line1 = ""; line2 = ""; hiddenStands = emptySet(); hitLabels = emptyList(); return
        }

        if (scanCounter++ % SCAN_INTERVAL_TICKS != 0) return

        show = false
        maniaEndNanos = 0L
        var l1 = ""
        var l2 = ""
        val combatType = SlayerManager.type
        val combatBoss = SlayerManager.bossEntity
        var boss: LivingEntity? = null

        if (combatType != null && combatBoss != null && combatBoss.isAlive && SlayerManager.isActiveSlayer()) {
            boss = combatBoss
            val r = computeCombat(combatType, combatBoss, SlayerManager.tier)
            l1 = r.first; l2 = r.second
        } else if (SkyblockLocation.`in`(SkyblockLocation.THE_RIFT)) {
            val bf = findBloodfiend(mc)
            if (bf != null) {
                boss = bf
                val r = computeRift(bf)
                l1 = r.first; l2 = r.second
            }
        }

        val hide = HashSet<Int>()
        if (boss != null) hideNametag(mc, boss, hide)
        scanHitBosses(mc, boss, hide)
        hiddenStands = hide
        if (boss != null && (l1.isNotEmpty() || l2.isNotEmpty())) {
            val bb = boss.boundingBox
            ax = (bb.minX + bb.maxX) / 2.0
            ay = bb.maxY - 0.7
            az = (bb.minZ + bb.maxZ) / 2.0
            line1 = l1; line2 = l2
            anchor = boss
            show = true
        } else {
            line1 = ""; line2 = ""; anchor = null
        }
    }

    private fun computeCombat(type: SlayerType, boss: LivingEntity, tier: Int): Pair<String, String> {
        val mc = Minecraft.getInstance()
        val stands = nearbyStandNames(boss, 2.0, 4.0)
        val hp = trackHp(boss.id, stands, type.bossNames)
        val maxHp = hpMaxSeen
        var l1 = ""
        var l2 = ""

        when (type) {
            SlayerType.REVENANT -> {
                if (stands.any { it.contains("Boom!", true) }) { l1 = "§c§lBOOM!"; title("boom", "§c§lBOOM!") }
            }

            SlayerType.SVEN -> {
                if (stands.any { it.contains("Calling the pups", true) }) { l1 = "§e§lPUPS!"; title("pups", "§e§lPUPS!") }
            }

            SlayerType.TARANTULA -> {
                if (hatchlingsActive) {
                    val a = hatchlingsAnchor
                    if (a != null && boss.position().distanceTo(a) > 0.35) {
                        hatchlingsActive = false; hatchlingsAnchor = null
                    } else {
                        l1 = "§e§lKILL HATCHLINGS"; title("hatch", "§e§lKILL HATCHLINGS")
                    }
                }
                val egg = stands.firstOrNull { EGG_SAC.matches(it) }
                if (EndAlertSettings.phaseEggHits && egg != null && stands.any { it.equals("SHOOT ME!", true) }) l2 = "§eEgg sac: §f$egg"
            }

            SlayerType.VOIDGLOOM -> {
                val v = boss.vehicle
                if (v != null) {
                    val remain = LASER_SECONDS - v.tickCount * 0.05
                    if (remain > -1.0) l1 = "§bLASER §f${fmt(remain)}s"
                }
                if (l1.isEmpty()) {
                    val hits = stands.firstNotNullOfOrNull { st ->
                        HITS.find(st)?.groupValues?.get(1)?.let { h ->
                            FishDiag.notNull(h.toIntOrNull(), "SlayerBossPhases.5") { "voidgloom hits not numeric: '$st'" }
                        }
                    }
                    if (hits != null) {
                        val max = when (tier) { 1 -> 15; 2 -> 30; 3 -> 60; else -> 100 }
                        l1 = "§d$hits§7/§d$max §7Hits"
                    }
                }
                if (l1.isEmpty()) {
                    val remain = beaconRemaining(mc)
                    if (remain != null) { l1 = "§4§lBEACON §f${fmt(remain.coerceAtLeast(0.0))}s"; title("beacon", "§4§lBEACON") }
                }
                l2 = healthSplit(hp, maxHp, if (tier >= 4) 6 else 3)
            }

            SlayerType.INFERNO -> {
                blazeDiag(mc, boss)
                val pillar = nearbyStandNames(boss, 25.0, 12.0).firstNotNullOfOrNull { FIRE_PILLAR.find(it)?.groupValues?.get(1) }
                if (EndAlertSettings.phaseFirePillar && pillar != null) { l1 = "§cFIRE PILLAR §f${pillar}s"; title("pillar", "§c§lFIRE PILLAR") }

                if (l1.isEmpty()) {
                    val shield = HELLION.entries.firstOrNull { sh -> stands.any { it.contains(sh.tag, true) } }
                    if (shield != null) {
                        val stand = stands.first { it.contains(shield.tag, true) }
                        val hits = HELLION_HITS.find(stand)?.groupValues?.get(1)
                        l1 = "${shield.color}§l${shield.tag.uppercase()}" + (hits?.let { " §7♨$it" } ?: "")
                    }
                }

                if (maxHp > 0.0 && hp > 0.0 && tier >= 3) {
                    val frac = hp / maxHp
                    if (lastHpFrac > 0.33 && frac <= 0.33) {
                        title("firepits", "§cFIRE PITS!")
                        if (EndAlertSettings.phaseFirePitSound) fishmod.utils.debug.FishDiag.guard("SlayerBossPhases.firePitSound", "fire pit sound '${EndAlertSettings.phaseFirePitSoundName}' failed") {
                            fishmod.utils.sound.SoundManager.play2D(
                                fishmod.utils.sound.SoundManager.preset(EndAlertSettings.phaseFirePitSoundName),
                                EndAlertSettings.phaseFirePitSoundVolume.coerceIn(0, 500) / 100f,
                                EndAlertSettings.phaseFirePitSoundPitch.toFloat().coerceIn(0f, 2f),
                                "firePitSound", 30,
                            )
                        }
                    }
                    lastHpFrac = frac
                }
                l2 = hpText(hp, maxHp)
            }
        }
        return l1 to l2
    }

    private var blazeDiagAt = 0L
    // TEMP diagnostics (2026-11-24): Blaze slayer cues reported not working; logs every nametag near the boss so the real format can be matched.
    private fun blazeDiag(mc: Minecraft, boss: LivingEntity) {
        val now = System.currentTimeMillis()
        if (now - blazeDiagAt < 2000L) return
        blazeDiagAt = now
        if (!fishmod.utils.DevOnly.isDev()) return
        val level = mc.level ?: return
        val sb = StringBuilder("[BlazeDiag] boss=${boss.type.descriptionId} id=${boss.id} y=${"%.1f".format(boss.y)} stands:")
        for (st in level.getEntitiesOfClass(ArmorStand::class.java, boss.boundingBox.inflate(12.0, 8.0, 12.0)) { it.hasCustomName() }) {
            val n = st.customName?.string ?: continue
            sb.append(" | '").append(n.replace(FishConstants.STRIP_COLOR_REGEX, "")).append("' d=").append("%.1f".format(Math.sqrt(st.distanceToSqr(boss)))).append(" dy=").append("%.1f".format(st.y - boss.y))
        }
        fishmod.utils.debug.FishDebug.LOGGER.info(sb.toString())
    }

    private enum class HELLION(val tag: String, val color: String, val dagger: String) {
        AURIC("Auric", "§e", "Firedust"),
        ASHEN("Ashen", "§8", "Firedust"),
        SPIRIT("Spirit", "§f", "Twilight"),
        CRYSTAL("Crystal", "§b", "Twilight"),
    }

    private fun findBloodfiend(mc: Minecraft): LivingEntity? {
        val self = mc.player ?: return null
        var best: AbstractClientPlayer? = null
        var bestD = 20.0 * 20.0
        for (p in mc.level?.players() ?: emptyList()) {
            if (p === self) continue
            if (p.name.string.trim() != "Bloodfiend") continue
            val d = p.distanceToSqr(self)
            if (d < bestD) { bestD = d; best = p }
        }
        return best
    }

    private fun computeRift(bf: LivingEntity): Pair<String, String> {
        val stands = nearbyStandNames(bf, 3.0, 4.0)
        val hp = trackHp(bf.id, stands, RIFT_NAMES)
        val maxHp = hpMaxSeen
        var l1 = ""
        var l2 = ""

        if (stands.any { TWINCLAWS.containsMatchIn(it) }) { l1 = "§6§lTWINCLAWS"; title("twin", "§6§lTWINCLAWS", 5_000L) }

        val v = bf.vehicle
        if (l1.isEmpty() && v != null && v.tickCount > 40) {
            val remain = MANIA_SECONDS - v.tickCount / 20.0
            if (remain > 0.0) { l1 = "§bMANIA"; maniaEndNanos = System.nanoTime() + (remain * 1e9).toLong() }
        }

        if (l1.isEmpty() && hp > 0.0 && maxHp > 0.0) {
            val steakAt = maxHp * 0.2
            if (hp <= steakAt) {
                l1 = "§c§lSTEAK!"
                if (!steakTitleFired) { steakTitleFired = true; title("steak", "§c§lSTEAK!", 2_000L) }
            } else if (hp - steakAt < 300.0) l1 = "§cHP till Steak: §f${(hp - steakAt).toInt()}"
        }

        if (hp > 0.0 && maxHp > 0.0) l2 = "§7${(hp / maxHp * 100.0).toInt()}%"
        return l1 to l2
    }

    @JvmStatic fun hidesNametag(id: Int): Boolean = id >= 0 && id in hiddenStands

    // Finds the vanilla HP nametag stand over the boss so the entity renderer can skip it.
    private fun hideNametag(mc: Minecraft, boss: LivingEntity, into: MutableSet<Int>) {
        if (!FishSettings.slayerPhaseHideNametag) return
        val level = mc.level ?: return
        val box = boss.boundingBox.inflate(3.0, 4.0, 3.0)
        // the HP stand and the "<name>'s SLAYER BOSS" stand are one vanilla nametag
        for (st in level.getEntitiesOfClass(ArmorStand::class.java, box) { it.hasCustomName() }) {
            val n = st.customName?.string?.replace(FishConstants.STRIP_COLOR_REGEX, "") ?: continue
            if (NAMETAG_HP.containsMatchIn(n) || n.endsWith("SLAYER BOSS")) into.add(st.id)
        }
    }

    // "Bosses You Hit": phase label (and hidden nametag) for slayer bosses I attacked, not just my own
    private fun scanHitBosses(mc: Minecraft, own: LivingEntity?, hide: MutableSet<Int>) {
        if (!FishSettings.slayerPhaseHitBosses || hitAt.isEmpty()) { hitLabels = emptyList(); return }
        val level = mc.level ?: return
        val now = System.currentTimeMillis()
        val out = ArrayList<HitLabel>()
        val iter = hitAt.entries.iterator()
        while (iter.hasNext()) {
            val ent = iter.next()
            val e = level.getEntity(ent.key) as? LivingEntity
            if (e == null || !e.isAlive || now - ent.value > HIT_FORGET_MS) { iter.remove(); continue }
            if (e === own) continue
            val stands = nearbyStandNames(e, 2.0, 4.0)
            val type = SlayerType.entries.firstOrNull { t -> stands.any { s -> t.bossNames.any { s.contains(it) } } } ?: continue
            hideNametag(mc, e, hide)
            val m = stands.firstNotNullOfOrNull { NAMETAG_CUR_MAX.find(it) } ?: continue
            val hp = hpNum(m.groupValues[1], m.groupValues[2]) ?: continue
            val maxHp = hpNum(m.groupValues[3], m.groupValues[4]) ?: continue
            if (maxHp <= 0.0) continue
            val tier = stands.firstNotNullOfOrNull { TIER_BEFORE_HP.find(it) }?.let { Roman.toInt(it.groupValues[1]) } ?: 0
            val steps = when (type) { SlayerType.VOIDGLOOM -> if (tier >= 4) 6 else 3; SlayerType.INFERNO -> if (tier >= 3) 3 else 2; else -> 0 }
            val text = if (steps > 1) healthSplit(hp, maxHp, steps) else "§7${(hp / maxHp * 100.0).toInt()}%"
            if (text.isNotEmpty()) out.add(HitLabel(e, text))
        }
        hitLabels = out
    }

    private fun nearbyStandNames(e: LivingEntity, radius: Double, up: Double): List<String> {
        val level = Minecraft.getInstance().level ?: return emptyList()
        val box = e.boundingBox.inflate(radius, up, radius)
        return level.getEntitiesOfClass(ArmorStand::class.java, box) { it.hasCustomName() }
            .mapNotNull { it.customName?.string?.replace(FishConstants.STRIP_COLOR_REGEX, "")?.trim() }
    }

    // "6.6M/10M" in HP colours; used as the Inferno health line
    private fun hpText(hp: Double, maxHp: Double): String {
        if (hp <= 0.0 || maxHp <= 0.0) return ""
        val f = hp / maxHp
        val c = when { f > 0.75 -> "§a"; f > 0.5 -> "§e"; f > 0.25 -> "§6"; else -> "§c" }
        return "$c${compactHp(hp)}§7/§a${compactHp(maxHp)}"
    }

    private fun compactHp(v: Double): String = when {
        v >= 1e9 -> "%.2fB".format(v / 1e9)
        v >= 1e6 -> "%.1fM".format(v / 1e6)
        v >= 1e4 -> "%.1fk".format(v / 1e3)
        else -> v.toLong().toString()
    }

    private fun healthSplit(hp: Double, maxHp: Double, steps: Int): String {
        if (!FishSettings.slayerPhaseHealthSplit || hp <= 0.0 || maxHp <= 0.0 || steps <= 1) return ""
        val step = maxHp / steps
        val phase = (steps - Math.ceil(hp / step).toInt() + 1).coerceIn(1, steps)
        return "§7Phase §e$phase/$steps"
    }

    private fun hpNum(n: String, suffix: String): Double? =
        n.replace(",", "").toDoubleOrNull()?.times(when (suffix.lowercase()) { "k" -> 1_000.0; "m" -> 1_000_000.0; "b" -> 1_000_000_000.0; else -> 1.0 })

    private fun trackHp(bossId: Int, allStands: List<String>, bossNames: Set<String>): Double {
        if (bossId != hpBossId) { hpBossId = bossId; hpMaxSeen = 0.0; lastHpFrac = 1.0; steakTitleFired = false }
        val stands = allStands.filter { st -> bossNames.any { st.contains(it) } }
        // Current nametags read "147M/150M❤" (current/max); older ones just "150M❤".
        val cm = stands.firstNotNullOfOrNull { NAMETAG_CUR_MAX.find(it) }
        if (cm != null) {
            val c = hpNum(cm.groupValues[1], cm.groupValues[2]); val mx = hpNum(cm.groupValues[3], cm.groupValues[4])
            if (c != null && mx != null) {
                if (mx > hpMaxSeen) hpMaxSeen = mx
                lastHp = c
                return c
            }
        }
        val cur = stands.firstNotNullOfOrNull { name ->
            NAMETAG_HP.find(name)?.let { m ->
                val n = FishDiag.notNull(m.groupValues[1].replace(",", "").toDoubleOrNull(), "SlayerBossPhases.4") { "boss nametag hp not numeric: '$name'" } ?: return@let null
                n * when (m.groupValues[2].lowercase()) { "k" -> 1_000.0; "m" -> 1_000_000.0; "b" -> 1_000_000_000.0; else -> 1.0 }
            }
        } ?: 0.0
        if (cur > hpMaxSeen) hpMaxSeen = cur
        lastHp = cur
        return cur
    }

    private fun beaconRemaining(mc: Minecraft): Double? {
        val self = mc.player ?: return null
        val level = mc.level ?: return null
        val box = self.boundingBox.inflate(16.0, 8.0, 16.0)
        val hasBeacon = level.getEntitiesOfClass(ArmorStand::class.java, box) { true }.any { st ->
            val h = st.getItemBySlot(EquipmentSlot.HEAD)
            !h.isEmpty && h.hoverName.string.contains("Beacon", true)
        }
        val now = System.currentTimeMillis()
        if (hasBeacon) {
            if (beaconSeenNanos == 0L) beaconSeenNanos = System.nanoTime()
            beaconLastSeenMs = now
        } else if (beaconSeenNanos != 0L && now - beaconLastSeenMs > 1_500L) {
            beaconSeenNanos = 0L
        }
        if (beaconSeenNanos == 0L) return null
        return BEACON_SECONDS - (System.nanoTime() - beaconSeenNanos) / 1_000_000_000.0
    }

    private fun title(key: String, text: String, cooldownMs: Long = TITLE_COOLDOWN_MS) {
        if (!FishSettings.slayerPhaseTitles) return
        val now = System.currentTimeMillis()
        if (now - (titleAt[key] ?: 0L) < cooldownMs) return
        titleAt[key] = now
        FishUtil.forceTitle(Component.literal(text), Component.empty(), 1_500)
    }

    private fun fmt(v: Double): String = String.format("%.1f", v)

    private fun renderHitLabels() {
        if (!enabled() || !FishSettings.slayerPhaseWorldText) return
        val k = FishSettings.slayerPhaseTextScale.coerceIn(20, 150) / 100f
        val walls = FishSettings.slayerPhaseThroughWalls
        for (hl in hitLabels) {
            if (!hl.e.isAlive) continue
            val p = EntityTools.getLerpedPos(hl.e)
            FishDraw.gizmoText(Component.literal(hl.text), Vec3(p.x, p.y + hl.e.bbHeight - 0.7 + 0.36 * k, p.z), 0.95f * k, -0x1, walls)
        }
    }

    private fun render() {
        renderHitLabels()
        if (!show || !enabled()) return
        val k = FishSettings.slayerPhaseTextScale.coerceIn(20, 150) / 100f
        val walls = FishSettings.slayerPhaseThroughWalls
        // Follow the boss every frame instead of the 5-tick scan position
        var bx = ax; var by = ay; var bz = az
        anchor?.takeIf { it.isAlive }?.let { e ->
            // anchor on the boss's interpolated position every frame (the scan position is up to 5 ticks old)
            val p = EntityTools.getLerpedPos(e)
            bx = p.x; by = p.y + e.bbHeight - 0.7; bz = p.z
        }
        var y = by + 0.36 * k
        if (line2.isNotEmpty() || line1.isNotEmpty()) y += 0.4 * k
        if (!FishSettings.slayerPhaseWorldText) return
        val me = maniaEndNanos
        val l1 = if (me != 0L) { val r = (me - System.nanoTime()) / 1e9; if (r > 0.0) "§bMANIA §f${fmt(r)}s" else "" } else line1
        if (l1.isNotEmpty()) FishDraw.gizmoText(Component.literal(l1), Vec3(bx, by, bz), 1.4f * k, -0x1, walls)
        if (line2.isNotEmpty()) FishDraw.gizmoText(Component.literal(line2), Vec3(bx, by + 0.36 * k, bz), 0.95f * k, -0x1, walls)
    }
}
