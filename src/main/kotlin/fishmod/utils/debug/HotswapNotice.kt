package fishmod.utils.debug

import fishmod.utils.FishUtil
import net.fabricmc.api.EnvType
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents
import net.fabricmc.loader.api.FabricLoader
import net.minecraft.network.chat.Component
import java.nio.file.Files

object HotswapNotice {
    private var read = 0L
    private var ticks = 0

    @JvmStatic
    fun init() {
        val fl = FabricLoader.getInstance()
        if (!fl.isDevelopmentEnvironment || fl.environmentType != EnvType.CLIENT) return
        val file = fl.gameDir.resolve("hotswap.log")
        Files.deleteIfExists(file)
        ClientTickEvents.END_CLIENT_TICK.register { mc ->
            if (++ticks % 20 != 0 || mc.player == null || !Files.exists(file)) return@register
            val size = Files.size(file)
            if (size <= read) { read = size; return@register }
            val bytes = Files.readAllBytes(file)
            val fresh = String(bytes, read.toInt(), (bytes.size - read).toInt())
            read = bytes.size.toLong()
            for (line in fresh.lines().filter { it.isNotBlank() }) {
                val color = if (line.startsWith("RESTART")) "§c" else if (line.startsWith("reloaded")) "§a" else "§e"
                FishUtil.addChatMessage(Component.literal("§7[Hotswap] $color$line"))
            }
        }
    }
}
