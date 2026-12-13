package fishmod.features.slayer

import fishmod.utils.FishUtil
import fishmod.utils.config.values.FishSettings
import fishmod.utils.debug.FishDiag
import net.minecraft.network.chat.Component

object SlayerTimer {

    private var startNanos = 0L
    private var pendingFullSpawn = false

    private var lastResultSeconds = -1.0
    private var lastWasPb = false

    private var lastKillNanos = 0L
    private var lastCycleSeconds = -1.0
    private var lastKilledCallMs = 0L

    private fun fullSpawnMode() = FishSettings.slayerTimerStartMode.equals("Fully Spawned", ignoreCase = true)

    @JvmStatic fun running(): Boolean = startNanos != 0L

    @JvmStatic
    fun elapsedSeconds(): Double =
        if (startNanos == 0L) 0.0 else (System.nanoTime() - startNanos) / 1_000_000_000.0

    @JvmStatic fun lastResultSeconds(): Double = lastResultSeconds
    @JvmStatic fun lastWasPb(): Boolean = lastWasPb
    @JvmStatic fun hasResult(): Boolean = lastResultSeconds >= 0.0

    @JvmStatic
    fun onBossSpawned() {
        lastResultSeconds = -1.0
        lastWasPb = false
        if (fullSpawnMode()) {
            pendingFullSpawn = true
            startNanos = 0L
        } else {
            startNanos = System.nanoTime()
            pendingFullSpawn = false
        }
    }

    @JvmStatic
    fun onBossEntityBound() {
        if (pendingFullSpawn && startNanos == 0L) {
            startNanos = System.nanoTime()
            pendingFullSpawn = false
        }
    }

    @JvmStatic
    fun onBossSlain(): Double {
        if (startNanos == 0L) return -1.0
        val secs = (System.nanoTime() - startNanos) / 1_000_000_000.0
        FishDiag.check(secs >= 0.0, "SlayerTimer.1") { "negative boss kill time $secs" }
        startNanos = 0L
        pendingFullSpawn = false
        return secs
    }

    @JvmStatic
    fun publishResult(seconds: Double, wasPb: Boolean) {
        lastResultSeconds = seconds
        lastWasPb = wasPb
        val t = SlayerManager.type
        if (t != null && FishSettings.slayerQolEnabled && EndAlertSettings.bossKillTimeChat)
            FishUtil.addChatMessage(Component.literal("§b[FM] §f${t.displayName} T${SlayerManager.tier} killed in §e" + "%.1f".format(seconds) + "s" + (if (wasPb) " §6§lPB!" else "")))
    }

    @JvmStatic
    fun onBossKilled() {
        val now = System.nanoTime()
        val nowMs = System.currentTimeMillis()
        if (nowMs - lastKilledCallMs < 3_000L) return
        lastKilledCallMs = nowMs
        if (lastKillNanos != 0L) lastCycleSeconds = (now - lastKillNanos) / 1_000_000_000.0
        FishDiag.check(lastKillNanos == 0L || lastCycleSeconds >= 0.0, "SlayerTimer.2") { "negative slayer cycle time $lastCycleSeconds" }
        lastKillNanos = now
    }

    @JvmStatic fun lastCycleSeconds(): Double = lastCycleSeconds

    @JvmStatic
    fun cycleElapsedSeconds(): Double =
        if (lastKillNanos == 0L) 0.0 else (System.nanoTime() - lastKillNanos) / 1_000_000_000.0

    @JvmStatic fun hasCycle(): Boolean = lastKillNanos != 0L

    @JvmStatic
    fun reset() {
        startNanos = 0L
        pendingFullSpawn = false
        lastResultSeconds = -1.0
        lastWasPb = false
        lastKillNanos = 0L
        lastCycleSeconds = -1.0
        lastKilledCallMs = 0L
    }
}
