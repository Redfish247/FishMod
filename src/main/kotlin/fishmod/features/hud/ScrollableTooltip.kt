package fishmod.features.hud

import fishmod.compat.curScreen
import fishmod.utils.config.values.FishSettings
import fishmod.utils.debug.FishDiag

object ScrollableTooltip {

    @JvmField var offsetX = 0f
    @JvmField var offsetY = 0f
    @JvmField var scaleOverride = 0f

    private var lastSlot = Int.MIN_VALUE

    @JvmStatic
    fun isEnabled(): Boolean = FishSettings.tooltipScrollEnabled

    private fun baseScale(): Float = FishSettings.tooltipScrollScale.coerceIn(30, 150) / 100f

    @JvmStatic
    fun effectiveScale(): Float = (baseScale() + scaleOverride / 10f).coerceIn(0.3f, 2.0f)

    private var scrollScreen: Any? = null

    @JvmStatic
    fun syncScreen() {
        val cur = net.minecraft.client.Minecraft.getInstance().curScreen
        if (cur !== scrollScreen && (offsetX != 0f || offsetY != 0f || scaleOverride != 0f)) {
            fishmod.utils.debug.FishDebug.LOGGER.debug("[TooltipScroll] screen changed, reset offset x={} y={}", offsetX, offsetY)
            resetScroll(); lastSlot = Int.MIN_VALUE
        }
        val mc = net.minecraft.client.Minecraft.getInstance().window
        val maxX = mc.guiScaledWidth.toFloat(); val maxY = mc.guiScaledHeight.toFloat()
        offsetX = offsetX.coerceIn(-maxX, maxX); offsetY = offsetY.coerceIn(-maxY, maxY)
    }

    @JvmStatic
    fun resetScroll() {
        offsetX = 0f; offsetY = 0f; scaleOverride = 0f
    }

    @JvmStatic
    fun trackHoveredSlot(slot: Int) {
        if (slot < 0) return
        if (slot != lastSlot) { resetScroll(); lastSlot = slot }
    }

    @JvmStatic
    fun onScroll(vertical: Double, slot: Int, shift: Boolean, ctrl: Boolean): Boolean {
        if (!isEnabled() || slot < 0) return false
        if (slot != lastSlot) { resetScroll(); lastSlot = slot }
        scrollScreen = net.minecraft.client.Minecraft.getInstance().curScreen

        if (!FishDiag.check(vertical.isFinite(), "ScrollableTooltip.1") { "non-finite scroll delta $vertical" }) return false
        val speed = FishSettings.tooltipScrollSpeed.coerceIn(1, 10)
        val amt = (vertical * speed).toFloat()
        when {
            shift && !ctrl -> offsetX -= amt
            ctrl && !shift -> {
                val next = (baseScale() + scaleOverride / 10f + (vertical * 0.05).toFloat()).coerceIn(0.3f, 2.0f)
                scaleOverride = (next - baseScale()) * 10f
            }
            else -> offsetY += amt
        }
        return true
    }
}
