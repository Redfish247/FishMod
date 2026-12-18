package fishmod.utils.debug

import io.netty.buffer.ByteBuf
import io.netty.channel.Channel
import net.minecraft.client.KeyMapping
import net.minecraft.network.ConnectionProtocol
import net.minecraft.network.protocol.Packet
import net.minecraft.network.protocol.PacketFlow

object DevReload {
    interface Impl {
        fun <T> wrap(owner: Any, listener: T): T
        fun existingKey(name: String): KeyMapping?
        fun rememberKey(key: KeyMapping)
        fun packet(p: Packet<*>)
        fun frame(protocol: ConnectionProtocol, flow: PacketFlow, buf: ByteBuf, channel: Channel)
        fun action(name: String)
        fun error(code: String, message: String, t: Throwable?)
        fun init()
    }

    private val impl: Impl? = if (!java.lang.Boolean.getBoolean("fishmod.dev")) null else
        runCatching { Class.forName("fishmod.dev.DevTools").getField("INSTANCE").get(null) as Impl }.getOrNull()

    @JvmField val enabled: Boolean = impl != null

    @JvmStatic
    fun <T> wrap(owner: Any, listener: T): T = impl?.wrap(owner, listener) ?: listener

    @JvmStatic
    fun existingKey(name: String): KeyMapping? = impl?.existingKey(name)

    @JvmStatic
    fun rememberKey(key: KeyMapping) { impl?.rememberKey(key) }

    @JvmStatic
    fun packet(p: Packet<*>) { impl?.packet(p) }

    @JvmStatic
    fun frame(protocol: ConnectionProtocol, flow: PacketFlow, buf: ByteBuf, channel: Channel) { impl?.frame(protocol, flow, buf, channel) }

    @JvmStatic
    fun action(name: String) { impl?.action(name) }

    @JvmStatic
    fun error(code: String, message: String, t: Throwable?) { impl?.error(code, message, t) }

    @JvmStatic
    fun init() { impl?.init() }
}
