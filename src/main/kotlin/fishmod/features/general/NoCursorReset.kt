package fishmod.features.general
import fishmod.compat.curScreen

import fishmod.utils.config.values.FishSettings
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents

object NoCursorReset {

    private var clock = System.currentTimeMillis()
    private var wasOpen = false
    private var lastScreen: net.minecraft.client.gui.screens.Screen? = null
    private var lastX = 0.0
    private var lastY = 0.0

    @JvmStatic
    fun init() {
        ClientTickEvents.END_CLIENT_TICK.register { mc ->
            val scr = mc.curScreen
            var restored = false
            if (scr != null) {
                if (FishSettings.noCursorReset && scr !== lastScreen && lastScreen is AbstractContainerScreen<*> && scr is AbstractContainerScreen<*>) {
                    val w = mc.window
                    val cx = w.screenWidth / 2.0
                    val cy = w.screenHeight / 2.0
                    if (Math.abs(mc.mouseHandler.xpos() - cx) < 2.0 && Math.abs(mc.mouseHandler.ypos() - cy) < 2.0 && (Math.abs(lastX - cx) > 2.0 || Math.abs(lastY - cy) > 2.0)) {
                        fishmod.compat.GLFW.glfwSetCursorPos(w.handle(), lastX, lastY)
                        restored = true
                        fishmod.utils.debug.FishTrace.log("net") { "NoCursorReset restored $lastX,$lastY between container screens" }
                    }
                }
                lastScreen = scr
                if (!restored) { lastX = mc.mouseHandler.xpos(); lastY = mc.mouseHandler.ypos() }
                wasOpen = true
                clock = System.currentTimeMillis()
            } else if (wasOpen) {
                lastScreen = null
                wasOpen = false
                clock = System.currentTimeMillis()
            }
        }
    }

    @JvmStatic
    fun shouldHook(): Boolean =
        FishSettings.noCursorReset &&
            System.currentTimeMillis() - clock < FishSettings.noCursorResetMs
}
