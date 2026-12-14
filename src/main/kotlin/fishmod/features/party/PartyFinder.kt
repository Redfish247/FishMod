package fishmod.features.party
import fishmod.utils.events.chatPlain
import fishmod.features.party.finder.FinderPf
import fishmod.compat.curScreen
import fishmod.utils.TextStrip

import fishmod.utils.FishMsg
import fishmod.utils.HypixelApi
import fishmod.utils.FishUtil
import fishmod.utils.TickScheduler
import fishmod.utils.config.values.FishSettings
import fishmod.utils.data.PartyTools
import fishmod.utils.debug.FishDiag
import fishmod.utils.dungeon.DungeonRole
import fishmod.utils.events.FishEvents
import fishmod.utils.rendering.DrawHooks
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents
import net.fabricmc.fabric.api.client.item.v1.ItemTooltipCallback
import net.fabricmc.fabric.api.event.Event
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.core.component.DataComponents
import net.minecraft.network.chat.Component
import net.minecraft.resources.Identifier
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import java.util.concurrent.ConcurrentHashMap
import java.util.regex.Pattern

object PartyFinder {

    private val CLASSES = listOf("Archer", "Tank", "Berserk", "Healer", "Mage")
    private val MEMBER = Pattern.compile("^\\s*(\\w{1,16}):?\\s+(Archer|Tank|Berserk|Healer|Mage)\\s*\\((\\d+)\\)\\s*$")
    private val LEVEL_REQ = Pattern.compile("Dungeon Level Required:\\s*(\\d+)")
    private val FLOOR = Pattern.compile("Floor:\\s*(?:Floor\\s+)?(\\w+)")
    private val SELECTED_CLASS = Pattern.compile("Currently Selected:\\s*(\\w+)")
    private val TOOLTIP_LAST_PHASE = Identifier.fromNamespaceAndPath("fishmod", "party_finder_tooltip_last")

    @Volatile private var capturedClass: String? = null

    private val PF_JOIN = Pattern.compile("^Party Finder > (\\w{1,16}) joined the dungeon group! \\((\\w+) Level \\d+\\)$")
    private val PB_LINE = Regex("^(\\d+):(\\d{2})\\s+(S\\+?)$")
    private val PF_LEADER = Regex("(\\w{1,16})['’]s? Party$")

    private val cache = ConcurrentHashMap<String, HypixelApi.DungeonData>()
    private val sbCache = ConcurrentHashMap<String, Double>()
    private val pending = ConcurrentHashMap.newKeySet<String>()
    private val kicked = ConcurrentHashMap.newKeySet<String>()
    @Volatile private var gen = 0
    private val failedAt = ConcurrentHashMap<String, Long>()

    @JvmStatic
    fun init() {
        DrawHooks.INVENTORY_SLOT_BEFORE.register { ctx, stack, x, y -> onSlotBefore(ctx, stack, x, y) }
        DrawHooks.INVENTORY_SLOT_AFTER.register { ctx, stack, x, y -> onSlot(ctx, stack, x, y) }
        ItemTooltipCallback.EVENT.addPhaseOrdering(Event.DEFAULT_PHASE, TOOLTIP_LAST_PHASE)
        ItemTooltipCallback.EVENT.register(TOOLTIP_LAST_PHASE, ItemTooltipCallback { stack, _, _, lines -> onTooltip(stack, lines) })
        ClientTickEvents.END_CLIENT_TICK.register { captureSelectedClass() }

        FishEvents.chat.register { text ->
            if (FishSettings.pfAutoKick && !fishmod.features.party.finder.Finder.ownsAutoKick()) {
                try {
                    val plain = text.chatPlain
                    val m = PF_JOIN.matcher(plain)
                    if (m.find()) tryAutoKick(m.group(1), m.group(2))
                    else if (plain.startsWith("Party Finder > ") && plain.contains("joined the dungeon group")) FishDiag.fail("PartyFinder.1", "PF join line didn't match: '$plain'")
                } catch (e: Exception) {
                    FishDiag.fail("PartyFinder.2", "auto-kick chat handler threw", e)
                }
            }
            false
        }
        FishEvents.worldChange.register { gen++; kicked.clear(); cache.clear(); sbCache.clear(); pending.clear(); failedAt.clear(); false }
    }

    private fun tryAutoKick(name: String, clazz: String?) {
        val mc = Minecraft.getInstance()
        val self = mc.player?.name?.string ?: return
        if (name.equals(self, ignoreCase = true)) return
        if (!PartyTools.amLeader()) return

        val key = name.lowercase()
        if (key in kicked) {
            mc.execute {
                FishMsg.send("§9AutoKick §7> re-kicking §e$name §7(previously kicked)")
                FishUtil.executeCommand("party kick $name")
            }
            return
        }

        val cached = cache[key]
        if (cached != null && !cached.failed) { evalThenFinish(name, key, clazz, cached); return }
        val g = gen
        HypixelApi.getByNameSilent(name) { d ->
            if (g != gen) return@getByNameSilent
            if (!d.failed) cache[key] = d
            if (d.failed) {
                fishmod.utils.debug.FishDebug.LOGGER.info("[PartyFinder] auto-kick lookup failed for {} ({})", name, d.failReason)
                mc.execute { FishMsg.send("§9AutoKick §7> couldn't look up §e$name§7, not kicking") }
                return@getByNameSilent
            }
            evalThenFinish(name, key, clazz, d)
        }
    }

    private fun evalThenFinish(name: String, key: String, clazz: String?, d: HypixelApi.DungeonData) {
        val base = evaluate(d, clazz)
        val sbMin = clazz?.let { sbReqFor(it) } ?: 0
        if (sbMin <= 0) { finishAutoKick(name, key, base); return }
        sbCache[key]?.let { finishAutoKick(name, key, base + sbReason(clazz!!, it, sbMin)); return }
        val g = gen
        HypixelApi.getProfileStats(Minecraft.getInstance(), name) { sb, _ ->
            if (g != gen) return@getProfileStats
            sbCache[key] = sb
            finishAutoKick(name, key, base + sbReason(clazz!!, sb, sbMin))
        }
    }

    private fun sbReason(clazz: String, sb: Double, min: Int): List<String> =
        if (sb >= 0 && sb < min) listOf("${clazz} SbLvl(${sb.toInt()}/$min)") else emptyList()

    private fun cataReqFor(clazz: String): Int = when (clazz.lowercase()) {
        "archer"  -> FishSettings.pfAutoKickArcherCata
        "berserk" -> FishSettings.pfAutoKickBerserkCata
        "healer"  -> FishSettings.pfAutoKickHealerCata
        "mage"    -> FishSettings.pfAutoKickMageCata
        "tank"    -> FishSettings.pfAutoKickTankCata
        else -> { FishDiag.fail("PartyFinder.4", "unknown class for cata req: '$clazz'"); 0 }
    }

    private fun sbReqFor(clazz: String): Int = when (clazz.lowercase()) {
        "archer"  -> FishSettings.pfAutoKickArcherSb
        "berserk" -> FishSettings.pfAutoKickBerserkSb
        "healer"  -> FishSettings.pfAutoKickHealerSb
        "mage"    -> FishSettings.pfAutoKickMageSb
        "tank"    -> FishSettings.pfAutoKickTankSb
        else -> { FishDiag.fail("PartyFinder.5", "unknown class for sb req: '$clazz'"); 0 }
    }

    private fun mpReqFor(clazz: String): Int = when (clazz.lowercase()) {
        "archer"  -> FishSettings.pfAutoKickArcherMp
        "berserk" -> FishSettings.pfAutoKickBerserkMp
        "healer"  -> FishSettings.pfAutoKickHealerMp
        "mage"    -> FishSettings.pfAutoKickMageMp
        "tank"    -> FishSettings.pfAutoKickTankMp
        else -> { FishDiag.fail("PartyFinder.6", "unknown class for mp req: '$clazz'"); 0 }
    }

    fun kick(name: String, reasons: List<String>) = finishAutoKick(name, name.lowercase(), reasons)

    private fun finishAutoKick(name: String, key: String, reasons: List<String>) {
        if (reasons.isEmpty() || !kicked.add(key)) return
        Minecraft.getInstance().execute {
            if (!PartyTools.amLeader()) { kicked.remove(key); return@execute }
            FishMsg.send("§9AutoKick §7> kicking §e$name§7: §f${reasons.joinToString(", ")}")
            if (FishSettings.pfAutoKickInform) {
                fishmod.utils.ChatQueue.enqueue("pc AutoKick $name: ${reasons.joinToString(", ")}")
                TickScheduler.scheduleTask({ FishUtil.executeCommand("party kick $name") }, 6)
            } else {
                FishUtil.executeCommand("party kick $name")
            }
        }
    }

    private fun evaluate(d: HypixelApi.DungeonData, clazz: String? = null): List<String> {
        val reasons = ArrayList<String>()

        clazz?.let { c ->
            val minCata = cataReqFor(c)
            if (minCata > 0 && d.cataLevel in 1 until minCata) reasons.add("$c Cata(${d.cataLevel}/$minCata)")
            val minMp = mpReqFor(c)
            if (minMp > 0 && d.magicalPower in 1 until minMp) reasons.add("$c MP(${d.magicalPower}/$minMp)")
        }

        val floor = FishSettings.pfAutoKickFloor.coerceIn(1, 7)
        val master = FishSettings.pfAutoKickMaster
        val maxSec = FishSettings.pfAutoKickMaxSeconds
        val prefix = if (master) "M" else "F"

        val pbRaw = (if (master) d.masterPbs else d.cataPbs).getOrNull(floor)?.trim() ?: ""
        val pb = PB_LINE.find(pbRaw)
        FishDiag.check(pb != null || pbRaw.isEmpty() || pbRaw == "N/A" || !pbRaw.contains(':'), "PartyFinder.7") { "PB string didn't parse: '$pbRaw' floor=$prefix$floor" }
        when {
            pb == null || pb.groupValues[3] != "S+" ->
                reasons.add("$prefix$floor PB(no S+/${fmt(maxSec)})")
            else -> {
                val secs = pb.groupValues[1].toInt() * 60 + pb.groupValues[2].toInt()
                if (secs > maxSec) reasons.add("$prefix$floor PB(${fmt(secs)}/${fmt(maxSec)})")
            }
        }

        val minK = FishSettings.pfAutoKickMinSecretsK
        if (minK > 0 && d.totalSecrets < minK * 1000L) {
            reasons.add("Secrets(${d.totalSecrets / 1000}k/${minK}k)")
        }
        return reasons
    }

    private fun fmt(sec: Int): String = "${sec / 60}:${(sec % 60).toString().padStart(2, '0')}"

    private fun inPartyFinder(): Boolean = FishSettings.pfMenuEnabled && pfTitle()

    private fun pfTitle(): Boolean {
        val s = Minecraft.getInstance().curScreen as? AbstractContainerScreen<*> ?: return false
        return fishmod.utils.ScreenTitle.plain(s) == "Party Finder"
    }

    private val loreCache = java.util.WeakHashMap<ItemStack, List<String>>()

    private fun lore(stack: ItemStack): List<String> = loreCache.getOrPut(stack) {
        stack.get(DataComponents.LORE)?.lines()?.map { TextStrip.plain(it.string) } ?: emptyList()
    }

    private fun captureSelectedClass() {
        val s = Minecraft.getInstance().curScreen as? AbstractContainerScreen<*> ?: return
        if (fishmod.utils.ScreenTitle.plain(s) != "Catacombs Gate") return
        for (slot in s.menu.slots) {
            for (line in lore(slot.item)) {
                val m = SELECTED_CLASS.matcher(line)
                if (m.find()) {
                    val c = m.group(1).lowercase().replaceFirstChar { it.uppercase() }
                    if (c in CLASSES) { capturedClass = c; return }
                    FishDiag.fail("PartyFinder.8", "Catacombs Gate selected class unknown: '$c'")
                }
            }
        }
    }

    fun myClass(): String? {
        val cfg = FishSettings.pfMyClass
        if (cfg in CLASSES) return cfg
        DungeonRole.currentClass?.let { return it.name.lowercase().replaceFirstChar { c -> c.uppercase() } }
        return capturedClass
    }

    private fun onSlotBefore(ctx: GuiGraphicsExtractor, stack: ItemStack, x: Int, y: Int) {
        if (!inPartyFinder()) return
        try { onSlotBeforeInner(ctx, stack, x, y) } catch (e: Exception) { FishDiag.fail("PartyFinder.9", "PF slot highlight threw", e) }
    }

    private fun onSlotBeforeInner(ctx: GuiGraphicsExtractor, stack: ItemStack, x: Int, y: Int) {
        if (stack.isEmpty || !stack.`is`(Items.PLAYER_HEAD)) return
        if (PfKind.kuudraTier(lore(stack)) != null) return

        val present = HashSet<String>()
        var minLevel = Int.MAX_VALUE
        for (line in lore(stack)) {
            val m = MEMBER.matcher(line)
            if (m.matches()) {
                present.add(m.group(2))
                FishDiag.notNull(m.group(3).toIntOrNull(), "PartyFinder.10") { "member level not numeric: '$line'" }?.let { if (it < minLevel) minLevel = it }
            }
        }

        if (FishSettings.pfHighlightNonCata50 && minLevel != Int.MAX_VALUE && minLevel < 50) {
            ctx.fill(x - 1, y - 1, x + 17, y + 17, 0x60FFAA00)
            return
        }

        if (!FishSettings.pfHighlightJoinable) return
        val mine = myClass() ?: return
        if (present.isEmpty() || mine in present) return
        ctx.fill(x - 1, y - 1, x + 17, y + 17, 0x6055FF55)
    }

    private fun onSlot(ctx: GuiGraphicsExtractor, stack: ItemStack, x: Int, y: Int) {
        if (!inPartyFinder() || stack.isEmpty || !stack.`is`(Items.PLAYER_HEAD)) return
        try { onSlotInner(ctx, stack, x, y) } catch (e: Exception) { FishDiag.fail("PartyFinder.11", "PF slot overlay threw", e) }
    }

    private fun onSlotInner(ctx: GuiGraphicsExtractor, stack: ItemStack, x: Int, y: Int) {
        if (!FishSettings.pfShowLevelReq && !FishSettings.pfShowMissingClasses) return
        if (PfKind.kuudraTier(lore(stack)) != null) return

        var levelReq = 0
        val present = HashSet<String>()
        for (line in lore(stack)) {
            if (FishSettings.pfShowLevelReq) {
                val m = LEVEL_REQ.matcher(line)
                if (m.find()) levelReq = FishDiag.notNull(m.group(1).toIntOrNull(), "PartyFinder.12") { "level req not numeric: '$line'" } ?: levelReq
            }
            if (FishSettings.pfShowMissingClasses) {
                val m = MEMBER.matcher(line)
                if (m.matches()) present.add(m.group(2))
            }
        }

        val font = Minecraft.getInstance().font
        val pose = ctx.pose()
        pose.pushMatrix()
        pose.translate(x.toFloat(), y.toFloat())

        if (FishSettings.pfShowLevelReq && levelReq > 0) {
            val s = levelReq.toString()
            pose.pushMatrix()
            pose.scale(0.75f, 0.75f)
            ctx.text(font, s, ((16f / 0.75f) - font.width(s)).toInt(), ((16f / 0.75f) - 7f).toInt(), 0xFFFF5555.toInt(), true)
            pose.popMatrix()
        }

        if (FishSettings.pfShowMissingClasses) {
            val missing = CLASSES.filter { it !in present }.map { it.first().toString() }
            if (missing.isNotEmpty() && missing.size < 5) {
                pose.pushMatrix()
                pose.scale(0.75f, 0.75f)
                ctx.text(font, missing.take(3).joinToString(""), 0, 0, 0xFF55FFFF.toInt(), true)
                if (missing.size > 3) ctx.text(font, missing.drop(3).joinToString(""), 0, 8, 0xFF55FFFF.toInt(), true)
                pose.popMatrix()
            }
        }

        pose.popMatrix()
    }

    private fun onTooltip(stack: ItemStack, lines: MutableList<Component>) {
        if (stack.isEmpty || !stack.`is`(Items.PLAYER_HEAD)) return
        if (FishSettings.pfTooltipStats && inPartyFinder()) try { onTooltipInner(lines) } catch (e: Exception) { FishDiag.fail("PartyFinder.13", "PF tooltip stats threw (lines=${lines.size})", e) }
        if (FinderPf.on() && pfTitle()) FishDiag.guard("PartyFinder.17", "PF tooltip FishMod rules threw") { finderTooltip(stack, lines) }
    }

    private fun finderTooltip(stack: ItemStack, lines: MutableList<Component>) {
        val leader = PF_LEADER.find(TextStrip.plain(stack.hoverName.string).trim())?.groupValues?.get(1) ?: return
        val kuudra = PfKind.kuudraTier(lines.map { TextStrip.plain(it.string) }) != null
        FinderPf.tooltip(lines, FinderPf.act(kuudra), leader)
    }

    private fun onTooltipInner(lines: MutableList<Component>) {
        if (PfKind.kuudraTier(lines.map { TextStrip.plain(it.string) }) != null) return

        var floor = 0
        var master = false
        for (comp in lines) {
            val p = TextStrip.plain(comp.string)
            if (p.contains("Master Mode")) master = true
            val fm = FLOOR.matcher(p)
            if (fm.find()) floor = parseFloor(fm.group(1))
        }

        val present = HashSet<String>()
        for (i in lines.indices) {
            val p = TextStrip.plain(lines[i].string)
            val m = MEMBER.matcher(p)
            if (!m.matches()) continue
            val name = m.group(1)
            val cls = m.group(2)
            val lvl = FishDiag.notNull(m.group(3).toIntOrNull(), "PartyFinder.14") { "tooltip member level not numeric: '$p'" } ?: 0
            present.add(cls)
            lines[i] = Component.literal(" §b$name: §e$cls ${classColor(lvl)}$lvl${statsFor(name, floor, master)}")
        }

        if (FishSettings.pfTooltipMissingList && lines.none { TextStrip.plain(it.string).trimStart().startsWith("Missing:") }) {
            val missing = CLASSES.filter { it !in present }
            if (missing.isNotEmpty()) {
                val mine = myClass()
                val rendered = missing.joinToString("§7, ") { if (it == mine) "§a§l$it§r" else "§7$it" }
                lines.add(Component.literal("§cMissing: $rendered"))
            }
        }
    }

    private fun statsFor(name: String, floor: Int, master: Boolean): String {
        val key = name.lowercase()
        val d = cache[key] ?: run {
            request(name)
            return if (failedAt.containsKey(key)) " §7(stats unavailable)" else " §7(…)"
        }
        if (d.failed) return " §7(stats unavailable)"
        val sb = StringBuilder(" §b(§6${d.cataLevel}§b)")
        if (FishSettings.pfShowSecrets && d.secretAverage != null) {
            sb.append(" §8[§a${d.totalSecrets}§8/§b${d.secretAverage}§8]")
        }
        if (FishSettings.pfShowPb) {
            val pb = (if (master) d.masterPbs else d.cataPbs).getOrNull(floor) ?: "N/A"
            sb.append(" §8[§9$pb§8]")
        }
        return sb.toString()
    }

    @JvmStatic
    fun cached(name: String): HypixelApi.DungeonData? = cache[name.lowercase()]

    @JvmStatic
    fun prefetch(name: String) = request(name)

    private fun request(name: String) {
        val key = name.lowercase()
        if (cache.containsKey(key)) return
        failedAt[key]?.let { if (System.currentTimeMillis() - it < 120_000) return }
        if (!pending.add(key)) return
        if (pending.size > 6) { pending.remove(key); return }
        val g = gen
        HypixelApi.getByNameSilent(name) { data ->
            if (g != gen) return@getByNameSilent
            pending.remove(key)
            if (data.failed) {
                fishmod.utils.debug.FishDebug.LOGGER.debug("PF stats lookup failed for {} ({})", name, data.failReason)
                failedAt[key] = System.currentTimeMillis()
            } else { failedAt.remove(key); cache[key] = data }
        }
    }

    private fun parseFloor(s: String): Int = s.toIntOrNull() ?: when (s.uppercase()) {
        "I" -> 1; "II" -> 2; "III" -> 3; "IV" -> 4; "V" -> 5; "VI" -> 6; "VII" -> 7
        "ENTRANCE" -> 0
        else -> { FishDiag.fail("PartyFinder.16", "unknown PF floor token '$s'"); 0 }
    }

    private fun classColor(level: Int): String = when {
        level >= 50 -> "§c§l"
        level >= 45 -> "§c"
        level >= 40 -> "§6"
        level >= 35 -> "§d"
        level >= 30 -> "§9"
        level >= 25 -> "§b"
        level >= 20 -> "§2"
        level >= 15 -> "§a"
        level >= 10 -> "§e"
        level >= 5 -> "§f"
        else -> "§7"
    }
}
