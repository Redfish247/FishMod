package fishmod.features.inventory

import fishmod.features.hud.*

import fishmod.features.extras.ExtrasSettings as S
import fishmod.utils.SkyblockLocation
import fishmod.utils.debug.FishDiag
import fishmod.utils.rendering.DrawHooks
import net.fabricmc.fabric.api.client.item.v1.ItemTooltipCallback
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.network.chat.Component
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object ItemOverlays {
    private val PET_LVL = Regex("\\[Lvl (\\d+)]")
    private val MINION_TIER = Regex("_GENERATOR_(\\d+)$")
    private class PetInfo(val nameC: Component, val lvl: String?, val max: Int)
    private val candyCache = java.util.WeakHashMap<ItemStack, String>()
    private val petCache = java.util.WeakHashMap<ItemStack, PetInfo>()
    private val OLD_STAMP = SimpleDateFormat("M/d/yy h:mm a", Locale.US)
    private val OUT_DATE = SimpleDateFormat("MMM d, yyyy", Locale.US)

    @JvmStatic
    fun init() {
        DrawHooks.INVENTORY_SLOT_AFTER.register { ctx, stack, x, y ->
            if (!(S.overlayItemLevels || S.overlayPetCandy) || !SkyblockLocation.inSkyblock()) return@register
            try { draw(ctx, stack, x, y) } catch (t: Throwable) { FishDiag.fail("ItemOverlays.1", "item overlay draw failed", t) }
        }
        ItemTooltipCallback.EVENT.register(ItemTooltipCallback { stack, _, _, lines ->
            if (!S.obtainedDateTooltip || !SkyblockLocation.inSkyblock()) return@ItemTooltipCallback
            try { obtained(stack)?.let { lines.add(Component.literal("§7Obtained: §f$it")) } }
            catch (t: Throwable) { FishDiag.fail("ItemOverlays.2", "obtained date tooltip failed", t) }
        })
    }

    private fun overlayText(stack: ItemStack): String? {
        val tag = stack.fishmodCustomDataTag() ?: return null
        val id = tag.getString("id").orElse("")
        val lv = S.overlayItemLevels
        if (lv && S.overlayBookLevel && (id == "ENCHANTED_BOOK" || stack.`is`(Items.ENCHANTED_BOOK))) {
            val ench = tag.getCompound("enchantments").orElse(null) ?: return null
            val keys = ench.keySet()
            if (keys.size != 1) return null
            val key = keys.first()
            val lvl = ench.getInt(key).orElse(0).takeIf { it > 0 } ?: ench.getString(key).orElse("").toIntOrNull() ?: return null
            return lvl.toString()
        }
        if (lv && S.overlayPetLevel && id == "PET") {
            val nameC = stack.hoverName
            var info = petCache[stack]
            if (info == null || info.nameC !== nameC) {
                val name = nameC.string
                info = PetInfo(nameC, PET_LVL.find(name)?.groupValues?.get(1), if (name.contains("Dragon")) 200 else 100)
                petCache[stack] = info
            }
            val lvl = info.lvl ?: return null
            if (S.overlayPetHideMax && lvl.toInt() >= info.max) return null
            return lvl
        }
        if (lv && S.overlayItemStars) {
            val stars = maxOf(tag.getIntOr("upgrade_level", 0), tag.getIntOr("dungeon_item_level", 0))
            if (stars > 0) return stars.toString()
        }
        if (lv && S.overlayMinionTier) MINION_TIER.find(id)?.let { return it.groupValues[1] }
        if (lv && S.overlayCakeYear && id == "NEW_YEAR_CAKE") {
            return tag.getInt("new_years_cake").orElse(0).takeIf { it > 0 }?.toString()
        }
        return null
    }

    private fun candy(stack: ItemStack): String? =
        candyCache.getOrPut(stack) { stack.fishmodCustomDataTag()?.let(::petTag) ?: "" }.ifEmpty { null }

    private fun petTag(tag: net.minecraft.nbt.CompoundTag): String? {
        val raw = tag.getString("petInfo").orElse("")
        if (raw.isEmpty()) return null
        val o = com.google.gson.JsonParser.parseString(raw).asJsonObject
        val candy = o.get("candyUsed")?.asInt ?: 0
        val boost = o.get("heldItem")?.asString == "PET_ITEM_TIER_BOOST"
        val out = (if (boost) "§6↑" else "") + (if (candy > 0) "§c$candy" else "")
        return out.ifEmpty { null }
    }

    private fun draw(ctx: GuiGraphicsExtractor, stack: ItemStack?, x: Int, y: Int) {
        if (stack == null || stack.isEmpty || stack.count > 1) return
        val font = Minecraft.getInstance().font
        if (S.overlayPetCandy) candy(stack)?.let { ctx.text(font, it, x, y, -1, true) }
        if (!S.overlayItemLevels) return
        val text = overlayText(stack) ?: return
        ctx.text(font, text, x + 17 - font.width(text), y + 9, S.overlayTextColor, true)
    }

    private fun obtained(stack: ItemStack): String? {
        val tag = stack.fishmodCustomDataTag() ?: return null
        val ms = tag.getLong("timestamp").orElse(0L)
        if (ms > 0L) return OUT_DATE.format(Date(ms))
        val raw = tag.getString("timestamp").orElse("")
        if (raw.isEmpty()) return null
        return try { OUT_DATE.format(OLD_STAMP.parse(raw)) } catch (_: Exception) { raw }
    }
}
