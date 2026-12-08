package fishmod.devcmd

import fishmod.compat.mainTarget
import fishmod.compat.showScreen
import fishmod.compat.speed
import fishmod.features.diana.ArrowGuess
import fishmod.features.diana.BurrowDetector
import fishmod.features.diana.CrownOfAvarice
import fishmod.features.diana.Diana
import fishmod.features.diana.DianaSettings
import fishmod.features.diana.DianaTracker
import fishmod.features.diana.DianaWarp
import fishmod.features.diana.DianaWaypoints
import fishmod.features.diana.SpadeGuess
import fishmod.utils.events.FishEvents
import fishmod.utils.events.chatRaw
import net.minecraft.core.BlockPos
import org.slf4j.LoggerFactory

object DianaHarness : Runnable {

    private val LOG = LoggerFactory.getLogger("FishMod/DianaTest")
    private val CLICK = Regex("""^\[fmtest] click (-?\d+) (-?\d+) (-?\d+)$""")

    override fun run() {
        LOG.info("Diana test mode on")
        FishEvents.particle.register { p ->
            val t = p.particle.type
            if (t === net.minecraft.core.particles.ParticleTypes.DUST || t === net.minecraft.core.particles.ParticleTypes.DRIPPING_LAVA)
                LOG.info("particle {} count={} speed={} off={},{},{} at {},{},{}", net.minecraft.core.registries.BuiltInRegistries.PARTICLE_TYPE.getKey(t), p.count, p.speed, p.xDist, p.yDist, p.zDist, p.x, p.y, p.z)
            false
        }
        FishEvents.chat.register { text ->
            val s = text.chatRaw
            if (!s.startsWith("[fmtest]")) return@register false
            when {
                s == "[fmtest] spade" -> SpadeGuess.onSpadeUse()
                s == "[fmtest] dump" -> dump()
                s == "[fmtest] clear" -> DianaWaypoints.clearAll()
                s == "[fmtest] enableall" -> enableAll()
                s == "[fmtest] mastersoff" -> with(DianaSettings) { dianaGuessing = false; dianaWarp = false; dianaRareMobs = false; dianaTracker = false; dianaAnnouncers = false }
                s == "[fmtest] masterson" -> with(DianaSettings) { dianaGuessing = true; dianaWarp = true; dianaRareMobs = true; dianaTracker = true; dianaAnnouncers = true }
                s == "[fmtest] pastevents" -> DianaTracker.openPastEvents()
                s == "[fmtest] warp" -> DianaWarp.warp(false)
                s == "[fmtest] crowndump" -> crownDump()
                s.startsWith("[fmtest] crownset ") -> CrownOfAvarice.wornCrown()?.let { CrownOfAvarice.set(it, s.substringAfterLast(' ').toLong()) }
                s.startsWith("[fmtest] subguess ") -> s.removePrefix("[fmtest] subguess ").trim().split(" ").map { it.toInt() }.chunked(3)
                    .map { BlockPos(it[0], it[1], it[2]) }.let { ArrowGuess.addGuess(it) }
                s == "[fmtest] openmenu" -> net.minecraft.client.Minecraft.getInstance().let { mc -> mc.schedule { mc.showScreen(fishmod.features.FishModScreen()) } }
                s == "[fmtest] closescreen" -> net.minecraft.client.Minecraft.getInstance().showScreen(null)
                s.startsWith("[fmtest] shot ") -> shot(s.removePrefix("[fmtest] shot ").trim())
                else -> CLICK.matchEntire(s)?.let { m ->
                    Diana.onBlockClick(BlockPos(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt()))
                }
            }
            LOG.info("marker: {}", s)
            false
        }
    }

    private fun shot(name: String) {
        val mc = net.minecraft.client.Minecraft.getInstance()
        fishmod.utils.TickScheduler.scheduleTask(Runnable {
            net.minecraft.client.Screenshot.grab(mc.gameDirectory, "diana_$name.png", mc.mainTarget, 1) { LOG.info("shot {}", name) }
        }, 10)
    }

    private fun enableAll() {
        with(DianaSettings) {
            dianaSubGuessText = true; dianaBeaconBeam = true; dianaChainEndTitle = true
            dianaWarpTitle = true; dianaHighlightRareMobs = true; dianaNoShuriken = true
            dianaMobTracker = "Event"; dianaMfTracker = true; dianaTextShadow = true; dianaDynamicOpacity = true
            dianaInqSpawnText = "Inq spawned! {since} mobs, {chance}%"
            dianaMsgChimera = "&dCUSTOM CHIM {mf}% #{amount} ({percentage})"
        }
        LOG.info("all optional Diana features enabled")
    }

    private fun crownDump() {
        val mc = net.minecraft.client.Minecraft.getInstance()
        val c = CrownOfAvarice.wornCrown() ?: return LOG.info("crown: none worn")
        LOG.info("crown total={}", CrownOfAvarice.total(c))
        c.getTooltipLines(net.minecraft.world.item.Item.TooltipContext.of(mc.level!!), mc.player, net.minecraft.world.item.TooltipFlag.NORMAL)
            .forEach { LOG.info("crown tooltip: {}", it.string) }
    }

    private fun dump() {
        LOG.info("waypoints ({}): chains={} hasSpade={} holding={}", DianaWaypoints.list.size, BurrowDetector.activeChains, Diana.hasSpade, Diana.holdingSpade)
        for (w in DianaWaypoints.list) LOG.info("  {} {} {} label='{}' dug={} warp={}", w.type, w.burrowType, w.pos.toShortString(), w.label, w.timesDug, w.warpHint)
    }
}
