package fishmod.utils

import fishmod.features.dungeon.ChatCommandState
import fishmod.utils.events.FishEvents
import fishmod.utils.debug.FishDiag
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents
import net.minecraft.client.Minecraft
import java.util.ArrayDeque

object ChatQueue {

    private const val MIN_GAP_MS = 1100L
    private const val DEDUP_MS = 3000L
    private const val MAX_PENDING = 5

    private val pending = ArrayDeque<String>()
    private var lastSentAt = 0L
    private var lastSentText = ""

    @JvmStatic
    fun init() {
        ClientTickEvents.END_CLIENT_TICK.register {
            try {
                flush()
            } catch (e: Exception) {
                FishDiag.fail("ChatQueue.1", "chat queue flush failed (${pending.size} pending)", e)
            }
        }
        FishEvents.worldChange.register { synchronized(pending) { pending.clear() }; false }
    }

    @JvmStatic
    fun enqueue(command: String) {
        val cmd = command.trim().removePrefix("/").trim()
        if (cmd.isEmpty()) return
        if (cmd.startsWith("pc ") && runCatching { net.fabricmc.loader.api.FabricLoader.getInstance().isDevelopmentEnvironment }.getOrDefault(false)) { fishmod.utils.FishUtil.addChatMessage(net.minecraft.network.chat.Component.literal("§7[dev] not sent: /$cmd")); return }
        synchronized(pending) {
            if (pending.contains(cmd)) return
            if (cmd == lastSentText && System.currentTimeMillis() - lastSentAt < DEDUP_MS) return
            pending.addLast(cmd)
            while (pending.size > MAX_PENDING) pending.removeFirst()
        }
    }

    private fun flush() {
        val mc = Minecraft.getInstance()
        if (mc.connection == null || mc.player == null) return
        if (System.currentTimeMillis() - lastSentAt < MIN_GAP_MS) return

        val cmd = synchronized(pending) { pending.pollFirst() } ?: return
        fishmod.utils.debug.FishTrace.log("net") { "chatqueue send '/$cmd' (queued=${pending.size})" }
        mc.connection!!.sendCommand(cmd)
        lastSentAt = System.currentTimeMillis()
        lastSentText = cmd
        ChatCommandState.lastPartyCommandAt = lastSentAt
    }
}
