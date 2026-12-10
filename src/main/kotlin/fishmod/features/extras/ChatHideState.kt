package fishmod.features.extras

import fishmod.compat.hud
import net.minecraft.network.chat.Component

object ChatHideState {

    @Volatile private var suppressedAtNanos = 0L
    @Volatile private var packetHidden: String? = null
    @Volatile private var packetHiddenAtNanos = 0L

    private fun strip(c: Component): String = c.string.replace(fishmod.utils.FishConstants.STRIP_COLOR_REGEX, "").trim()

    @JvmStatic
    fun onPacketChat(content: Component, hide: Boolean) {
        packetHidden = if (hide) strip(content) else null
        packetHiddenAtNanos = System.nanoTime()
    }

    @JvmStatic
    fun consumeHidden(message: Component?): Boolean {
        val want = packetHidden ?: return false
        if (message == null) return false
        if (System.nanoTime() - packetHiddenAtNanos > 1_000_000_000L) { packetHidden = null; return false }
        val got = strip(message)
        if (if (want.isEmpty()) got.isNotEmpty() else !got.endsWith(want)) return false
        packetHidden = null
        return true
    }

    @JvmStatic
    fun noteSuppressed() {
        suppressedAtNanos = System.nanoTime()
    }

    @JvmStatic
    fun dropPrecedingBlank(hud: net.minecraft.client.gui.components.ChatComponent) {
        try {
            val now = net.minecraft.client.Minecraft.getInstance().hud?.guiTicks ?: return
            val acc = hud as? fishmod.mixin.FishChatInvoker ?: return
            val messages = acc.messages ?: return
            val top = messages.firstOrNull() ?: return
            if (now - top.addedTime() > 1) return
            if (top.content().string.replace(fishmod.utils.FishConstants.STRIP_COLOR_REGEX, "").isNotBlank()) return
            messages.removeAt(0)
            fishmod.utils.ChatRefresh.refreshKeepScroll(acc)
        } catch (e: Exception) {
            fishmod.utils.debug.FishDiag.fail("ChatHideState.1", "dropping blank before hidden line failed", e)
        }
    }

    @JvmStatic
    fun shouldSwallowBlank(message: Component?, plain: String): Boolean {
        if (message == null) return false
        if (System.nanoTime() - suppressedAtNanos > 40_000_000L) return false
        val s = plain.trim()
        if (s.isNotEmpty()) return false
        suppressedAtNanos = System.nanoTime()
        return true
    }
}
