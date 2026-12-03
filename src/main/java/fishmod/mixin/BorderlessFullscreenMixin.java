package fishmod.mixin;

// idea from BorderlessFullscreen (b100)
//? if <26.3 {
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.platform.Window;
import fishmod.utils.config.values.FishSettings;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.glfw.GLFWVidMode;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(Window.class)
public class BorderlessFullscreenMixin {

    @WrapOperation(method = "setMode", at = @At(value = "INVOKE", target = "Lorg/lwjgl/glfw/GLFW;glfwSetWindowMonitor(JJIIIII)V"))
    private void fishmod$borderless(long window, long monitor, int x, int y, int w, int h, int refresh, Operation<Void> original) {
        if (monitor == 0L) {
            GLFW.glfwSetWindowAttrib(window, GLFW.GLFW_DECORATED, GLFW.GLFW_TRUE);
            original.call(window, monitor, x, y, w, h, refresh);
            return;
        }
        if (!FishSettings.borderlessFullscreen) {
            original.call(window, monitor, x, y, w, h, refresh);
            return;
        }
        GLFWVidMode mode = GLFW.glfwGetVideoMode(monitor);
        int[] mx = new int[1];
        int[] my = new int[1];
        GLFW.glfwGetMonitorPos(monitor, mx, my);
        GLFW.glfwSetWindowAttrib(window, GLFW.GLFW_DECORATED, GLFW.GLFW_FALSE);
        original.call(window, 0L, mx[0], my[0], mode != null ? mode.width() : w, mode != null ? mode.height() : h, GLFW.GLFW_DONT_CARE);
    }
}
//?} else {
/*public class BorderlessFullscreenMixin {
}
*///?}
