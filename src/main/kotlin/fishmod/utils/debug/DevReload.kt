package fishmod.utils.debug

import fishmod.FishModInit
import fishmod.utils.FishUtil
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback
import net.fabricmc.fabric.api.client.command.v2.ClientCommands
import net.minecraft.client.KeyMapping
import net.minecraft.network.chat.Component
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Proxy

object DevReload {
    @JvmField val enabled: Boolean = java.lang.Boolean.getBoolean("fishmod.dev")
    @Volatile private var gen = 0

    private class Gate(val gen: Int) { @Volatile var alive = true }

    private val gates = HashMap<Pair<Int, Class<*>>, MutableList<Gate>>()
    private val keys = HashMap<String, KeyMapping>()

    @JvmStatic
    fun <T> wrap(owner: Any, listener: T): T {
        if (!enabled || listener == null) return listener
        val cls = (listener as Any).javaClass
        if (Proxy.isProxyClass(cls) || !cls.name.startsWith("fishmod.")) return listener
        val ifaces = cls.interfaces
        if (ifaces.isEmpty()) return listener
        val gate = Gate(gen)
        synchronized(gates) {
            val list = gates.getOrPut(System.identityHashCode(owner) to cls) { ArrayList() }
            list.removeAll { if (it.gen < gate.gen) { it.alive = false; true } else false }
            list.add(gate)
        }
        @Suppress("UNCHECKED_CAST")
        return Proxy.newProxyInstance(cls.classLoader, ifaces) { _, m, args ->
            val a = args ?: emptyArray()
            if (m.declaringClass == Any::class.java) return@newProxyInstance m.invoke(listener, *a)
            if (!gate.alive) return@newProxyInstance when {
                m.returnType == java.lang.Boolean.TYPE || m.returnType == java.lang.Boolean::class.java -> true
                a.isNotEmpty() && a[0] != null && m.returnType.isInstance(a[0]) -> a[0]
                else -> runCatching { m.returnType.getField("PASS").get(null) }.getOrNull()
            }
            try { m.invoke(listener, *a) } catch (e: InvocationTargetException) { throw e.targetException }
        } as T
    }

    @JvmStatic
    fun existingKey(name: String): KeyMapping? = if (enabled && gen > 0) keys[name] else null

    @JvmStatic
    fun rememberKey(key: KeyMapping) { if (enabled) keys[key.name] = key }

    @JvmStatic
    fun init() {
        if (!enabled) return
        ClientCommandRegistrationCallback.EVENT.register { dispatcher, _ ->
            dispatcher.register(ClientCommands.literal("fm").then(ClientCommands.literal("reload").executes { reload(); 1 }))
        }
    }

    private fun reload() {
        try { fishmod.utils.config.ConfigRoot.manager.save() } catch (t: Throwable) { FishDiag.fail("DevReload.save", "config save failed", t) }
        gen++
        try {
            FishModInit().onInitializeClient()
            FishUtil.addChatMessage(Component.literal("§7[Hotswap] §areloaded all features §8(rejoin for new commands)"))
        } catch (t: Throwable) {
            FishUtil.addChatMessage(Component.literal("§7[Hotswap] §creload stopped: $t"))
        }
    }
}
