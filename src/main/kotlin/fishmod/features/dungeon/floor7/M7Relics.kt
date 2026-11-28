package fishmod.features.dungeon.floor7
import fishmod.utils.events.chatRaw
import fishmod.compat.hudHidden

import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.blaze3d.vertex.VertexConsumer
import fishmod.features.FishHudEditor
import fishmod.features.HudPreview
import fishmod.features.dungeon.PbMessages
import fishmod.utils.ChatQueue
import fishmod.utils.FishConstants
import fishmod.utils.Fmt
import fishmod.utils.SkyblockLocation
import fishmod.utils.FishUtil
import fishmod.utils.config.values.FishSettings
import fishmod.utils.config.values.Floor7Settings
import fishmod.utils.dungeon.DialogueCompat
import fishmod.utils.dungeon.NecronDeath
import fishmod.utils.dungeon.BossPhase
import fishmod.utils.events.FishEvents
import fishmod.utils.rendering.FishDraw
import fishmod.utils.rendering.RenderHooks
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents
import net.minecraft.client.DeltaTracker
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.network.chat.Component
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import java.util.regex.Pattern
import fishmod.utils.debug.FishDiag

object M7Relics {

    private enum class Relic(val itemName: String, val cauldron: Vec3, val argb: Int, val code: String) {
        RED("Corrupted Red Relic", Vec3(51.5, 7.5, 42.5), 0xC0FF0000.toInt(), "Â§c"),
        ORANGE("Corrupted Orange Relic", Vec3(57.5, 7.5, 42.5), 0xC0FF7200.toInt(), "Â§6"),
        GREEN("Corrupted Green Relic", Vec3(49.5, 7.5, 44.5), 0xC000FF00.toInt(), "Â§a"),
        BLUE("Corrupted Blue Relic", Vec3(59.5, 7.5, 44.5), 0xC0008AFF.toInt(), "Â§b"),
        PURPLE("Corrupted Purple Relic", Vec3(54.5, 7.5, 41.5), 0xC081006F.toInt(), "Â§5");
    }

    private const val NAME = "Relic Countdown"
    // Necron death -> relic stands, measured by NoammAddons: 50-63t
    private const val SPAWN_TICKS = 55
    private val COLOR = FishConstants.STRIP_COLOR_REGEX
    private const val RESTART_GUARD_MS = 30_000L

    @Volatile private var spawnEndMs = 0L
    private var spawned = false
    private val PICKUP = Pattern.compile("^(\\w{3,16}) picked the Corrupted (\\w{3,6}) Relic!$")
    private var p5StartMs = 0L
    private var myRelic: Relic? = null
    private val pickers = HashMap<Relic, String>()
    private val placed = LinkedHashMap<Relic, Double>()

    @JvmStatic
    fun inRelicPhase(): Boolean = p5StartMs != 0L && !ownPlaced && placed.size < 5 &&
        BossPhase.getFloor() == "M7" && SkyblockLocation.inDungeon()

    private var ownPlaced = false

    @JvmStatic
    fun blockSlot9Scroll(): Boolean {
        if (!Floor7Settings.relicSlot9ScrollLock || !inRelicPhase()) return false
        return Minecraft.getInstance().player?.inventory?.selectedSlot == 8
    }

    @JvmStatic
    fun init() {
        FishHudEditor.register(
            NAME,
            { FishSettings.relicTimerHudX }, { v -> FishSettings.relicTimerHudX = v },
            { FishSettings.relicTimerHudY }, { v -> FishSettings.relicTimerHudY = v },
            60, 12,
            { FishSettings.relicTimerScale }, { v -> FishSettings.relicTimerScale = v },
            { Floor7Settings.relicStartHud }
        )
        HudPreview.register(NAME) { HudPreview.text(listOf(label(1850))) }

        FishEvents.chat.register { text ->
            val msg = COLOR.replace(text.chatRaw, "")
            if (DialogueCompat.isNecronEnd(msg) && System.currentTimeMillis() - p5StartMs > RESTART_GUARD_MS) {
                p5StartMs = System.currentTimeMillis()
                myRelic = null; ownPlaced = false
                pickers.clear(); placed.clear()
            } else if (p5StartMs != 0L || BossPhase.getFloor() == "M7") {
                val m = PICKUP.matcher(msg)
                if (!m.find()) {
                    if (msg.contains(" picked the Corrupted ")) FishDiag.fail("M7Relics.1", "relic pickup line didn't match: '$msg'")
                } else {
                    val relic = Relic.entries.firstOrNull { it.itemName == "Corrupted ${m.group(2)} Relic" }
                    if (relic == null) FishDiag.fail("M7Relics.2", "unknown relic colour '${m.group(2)}'")
                    if (relic != null) pickers[relic] = m.group(1)
                    if (m.group(1) == Minecraft.getInstance().player?.gameProfile?.name) myRelic = relic
                }
            }
            false
        }
        NecronDeath.onDeath {
            if (Floor7Settings.relicStartHud && BossPhase.getFloor() == "M7") { spawnEndMs = System.currentTimeMillis() + SPAWN_TICKS * 50L; spawned = false }
        }
        FishEvents.worldChange.register { spawnEndMs = 0L; p5StartMs = 0L; ownPlaced = false; spawned = false; myRelic = null; pickers.clear(); placed.clear(); relicStands.clear(); false }
        ClientTickEvents.END_CLIENT_TICK.register {
            try { BossPhase.checkNecronBar(); checkRelics() } catch (e: Exception) { FishDiag.fail("M7Relics.3", "relic placed check threw (placed=${placed.size})", e) }
        }

        RenderHooks.NO_DEPTH_FILLED.register { _, m, vc ->
            try { renderBox(m, vc) } catch (e: Exception) { FishDiag.fail("M7Relics.4", "relic cauldron render threw", e) }
        }
    }

    private val relicStands = ArrayList<ArmorStand>()
    private var idleTick = 0

    private fun checkRelics() {
        val level = Minecraft.getInstance().level ?: return
        if (BossPhase.getFloor() != "M7" || !SkyblockLocation.inDungeon()) { myRelic = null; return }
        val wantSpawn = !spawned && !(spawnEndMs == 0L && p5StartMs != 0L)
        val wantAll = Floor7Settings.relicTimesEnabled && p5StartMs != 0L && placed.size < Relic.entries.size
        if (!wantSpawn && myRelic == null && !wantAll) return
        val early = myRelic == null && !wantAll && spawnEndMs == 0L && BossPhase.getPhase() < 8
        if (early && ++idleTick % 5 != 0) return
        var spawnSeen = false
        relicStands.clear()
        for (e in level.entitiesForRendering()) {
            if (e !is ArmorStand) continue
            val stack = e.getItemBySlot(EquipmentSlot.HEAD)
            if (stack.isEmpty) continue
            val head = stack.hoverName.string
            if (head.contains("Corrupted")) spawnSeen = true
            if (head.contains("Relic")) relicStands += e
        }
        if (wantSpawn && spawnSeen) {
            spawned = true
            spawnEndMs = 0L
            BossPhase.onRelicSpawn()
            if (p5StartMs == 0L) { p5StartMs = System.currentTimeMillis(); myRelic = null; ownPlaced = false; pickers.clear(); placed.clear() }
        }
        checkPlaced()
        checkAllPlaced()
    }

    private fun onCauldron(e: ArmorStand, relic: Relic): Boolean {
        val dx = e.x - (relic.cauldron.x + 0.5); val dz = e.z - (relic.cauldron.z + 0.5)
        return dx * dx + dz * dz < 1.5 * 1.5
    }

    // Relic armor stand sitting on its cauldron = placed (NoammAddons M7Relics).
    private fun checkPlaced() {
        val relic = myRelic ?: return
        if (relicStands.none { onCauldron(it, relic) }) return
        myRelic = null
        ownPlaced = true
        val secs = (System.currentTimeMillis() - p5StartMs) / 1000.0
        FishDiag.check(p5StartMs != 0L && secs >= 0, "M7Relics.5") { "relic placed with bad P5 start (start=$p5StartMs secs=$secs)" }
        val color = relic.name.lowercase().replaceFirstChar { it.uppercase() }
        PbMessages.announce(FishSettings.pbMessagesRelics, "relic:${relic.name}",
            Component.literal("${relic.code}$color Relic Â§aplaced in"), secs)
    }

    private fun checkAllPlaced() {
        if (!Floor7Settings.relicTimesEnabled || p5StartMs == 0L || placed.size == Relic.entries.size) return
        val now = System.currentTimeMillis()
        for (e in relicStands) for (relic in Relic.entries) {
            if (relic !in placed && onCauldron(e, relic)) placed[relic] = (now - p5StartMs) / 1000.0
        }
        if (placed.size < Relic.entries.size) return
        for ((relic, secs) in placed) {
            val color = relic.name.lowercase().replaceFirstChar { it.uppercase() }
            val who = pickers[relic] ?: run { fishmod.utils.debug.FishDebug.LOGGER.debug("[M7Relics] no picker recorded for {} relic (pickers={})", relic.name, pickers.keys); "?" }
            val time = PbMessages.fmt(secs)
            if (Floor7Settings.relicTimesParty) ChatQueue.enqueue("pc $color Relic: $time ($who)")
            else FishUtil.addChatMessage(Component.literal("${relic.code}$color RelicÂ§7: Â§e$time Â§7($who)"))
        }
    }

    private fun heldRelic(): Relic? {
        val p = Minecraft.getInstance().player ?: return null
        val name = COLOR.replace(p.mainHandItem.hoverName.string, "").trim()
        return Relic.entries.firstOrNull { name == it.itemName }
    }

    private fun renderBox(matrices: PoseStack, vc: VertexConsumer) {
        if (!Floor7Settings.relicStartHud || !Floor7Settings.relicHighlight || !SkyblockLocation.inDungeon() || SkyblockLocation.`in`(SkyblockLocation.KUUDRA) || !BossPhase.inP5() || ownPlaced) return
        val relic = heldRelic() ?: return
        if (relic in placed) return
        val c = relic.cauldron
        val box = AABB(c.x - 0.5, c.y - 0.5, c.z - 0.5, c.x + 0.5, c.y + 0.5, c.z + 0.5)
        FishDraw.renderFilled(matrices, vc, box, FishDraw.toFloats((0x66 shl 24) or (relic.argb and 0xFFFFFF)))
        FishDraw.renderThickOutline(matrices, vc, box, FishDraw.toFloats(relic.argb), 0.02)
    }

    private fun label(leftMs: Long) = "Â§dRelic Â§f" + Fmt.f2(leftMs / 1000.0) + "s"

    @JvmStatic
    fun renderHud(ctx: GuiGraphicsExtractor, tick: DeltaTracker) {
        if (!Floor7Settings.relicStartHud) return
        val left = spawnEndMs - System.currentTimeMillis()
        FishDiag.check(left <= SPAWN_TICKS * 50L + 1000L, "M7Relics.7") { "relic spawn timer too far in future: ${left}ms" }
        if (left <= 0L) return
        val mc = Minecraft.getInstance()
        if (mc.player == null || mc.hudHidden) return
        val sc = FishSettings.relicTimerScale.toFloat()
        ctx.pose().pushMatrix()
        ctx.pose().translate(FishSettings.relicTimerHudX.toFloat(), FishSettings.relicTimerHudY.toFloat())
        ctx.pose().scale(sc, sc)
        ctx.text(mc.font, label(left), 0, 0, -1, true)
        ctx.pose().popMatrix()
    }
}
