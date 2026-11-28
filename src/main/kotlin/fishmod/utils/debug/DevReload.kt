package fishmod.utils.debug

import fishmod.FishModInit
import fishmod.utils.FishUtil
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback
import net.minecraft.network.chat.Component
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Proxy

object DevReload {
    @JvmField val enabled: Boolean = java.lang.Boolean.getBoolean("fishmod.dev")
    @Volatile private var gen = 0

    @JvmStatic
    fun wrap(listener: Any?): Any? {
        if (!enabled || listener == null || Proxy.isProxyClass(listener.javaClass)) return listener
        if (!listener.javaClass.name.startsWith("fishmod.")) return listener
        val ifaces = listener.javaClass.interfaces
        if (ifaces.isEmpty()) return listener
        val mine = gen
        return Proxy.newProxyInstance(listener.javaClass.classLoader, ifaces) { _, m, args ->
            val a = args ?: emptyArray()
            if (m.declaringClass == Any::class.java) return@newProxyInstance m.invoke(listener, *a)
            if (gen != mine) return@newProxyInstance when {
                m.returnType == java.lang.Boolean.TYPE -> true
                a.isNotEmpty() && a[0] != null && m.returnType.isInstance(a[0]) -> a[0]
                else -> null
            }
            try { m.invoke(listener, *a) } catch (e: InvocationTargetException) { throw e.targetException }
        }
    }

    @JvmStatic
    fun init() {
        if (!enabled) return
        ClientCommandRegistrationCallback.EVENT.register { dispatcher, _ ->
            dispatcher.register(ClientCommandManager.literal("fm").then(ClientCommandManager.literal("reload").executes { reload(); 1 }))
        }
    }

    private fun reload() {
        try { fishmod.utils.config.ConfigRoot.manager.save() } catch (t: Throwable) { FishDiag.fail("DevReload.save", "config save failed", t) }
        gen++
        try {
            FishModInit().onInitializeClient()
            FishUtil.addChatMessage(Component.literal("§7[Hotswap] §areloaded all features"))
        } catch (t: Throwable) {
            FishUtil.addChatMessage(Component.literal("§7[Hotswap] §creload stopped: $t"))
        }
    }
}
