package fishmod.features.hud

import fishmod.utils.data.ItemTools
import fishmod.utils.debug.FishDiag
import net.minecraft.util.ARGB
import net.minecraft.world.item.ItemStack
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.reflect.TypeToken
import java.io.File
import java.io.FileReader

object ItemCustomizationStore {

    data class Keyframe(val color: Int, val time: Float)
    data class AnimatedDye(val keyframes: List<Keyframe>, val cycleBack: Boolean, val delay: Float, val duration: Float)
    data class ArmorTrimId(val material: String, val pattern: String)

    private const val FILE_PATH = "config/fishmod-item-customization.json"
    private val GSON: Gson = GsonBuilder().setPrettyPrinting().create()

    private data class Data(
        val dyeColors: MutableMap<String, Int> = HashMap(),
        val animatedDyes: MutableMap<String, AnimatedDye> = HashMap(),
        val armorTrims: MutableMap<String, ArmorTrimId> = HashMap(),
        val itemNames: MutableMap<String, String> = HashMap(),
        val modelIds: MutableMap<String, String> = HashMap()
    ) {
        fun isEmpty() = dyeColors.isEmpty() && animatedDyes.isEmpty() && armorTrims.isEmpty() && itemNames.isEmpty() && modelIds.isEmpty()
    }

    @JvmStatic fun hasAny(): Boolean = !data.isEmpty() || !remote.isEmpty()

    private var data = Data()

    private val remote = Data()

    @JvmStatic fun setRemote(uuid: String, name: String?, model: String?, dye: Int?, animated: AnimatedDye?, trim: ArmorTrimId?) {
        name?.let { remote.itemNames[uuid] = it }
        model?.let { remote.modelIds[uuid] = it }
        if (animated != null) remote.animatedDyes[uuid] = animated else dye?.let { remote.dyeColors[uuid] = it }
        trim?.let { remote.armorTrims[uuid] = it }
    }

    @JvmStatic fun clearRemotePlayer(prefix: String) {
        remote.dyeColors.keys.removeIf { it.startsWith(prefix) }
        remote.animatedDyes.keys.removeIf { it.startsWith(prefix) }
        remote.armorTrims.keys.removeIf { it.startsWith(prefix) }
        remote.itemNames.keys.removeIf { it.startsWith(prefix) }
        remote.modelIds.keys.removeIf { it.startsWith(prefix) }
    }

    @JvmStatic fun clearRemote() {
        remote.dyeColors.clear(); remote.animatedDyes.clear(); remote.armorTrims.clear()
        remote.itemNames.clear(); remote.modelIds.clear()
    }

    fun own(uuid: String) = Own(data.dyeColors[uuid], data.animatedDyes[uuid], data.armorTrims[uuid], data.itemNames[uuid], data.modelIds[uuid])
    class Own(val dye: Int?, val animated: AnimatedDye?, val trim: ArmorTrimId?, val name: String?, val model: String?) {
        fun isEmpty() = dye == null && animated == null && trim == null && name == null && model == null
    }

    init { load() }

    @JvmStatic fun getDyeColor(uuid: String): Int? = data.dyeColors[uuid] ?: remote.dyeColors[uuid]
    @JvmStatic fun setDyeColor(uuid: String, argb: Int) { data.dyeColors[uuid] = argb; data.animatedDyes.remove(uuid); save() }
    @JvmStatic fun removeDyeColor(uuid: String) { if (data.dyeColors.remove(uuid) != null) save() }

    @JvmStatic fun getAnimatedDye(uuid: String): AnimatedDye? = data.animatedDyes[uuid] ?: remote.animatedDyes[uuid]
    @JvmStatic fun removeAnimatedDye(uuid: String) { if (data.animatedDyes.remove(uuid) != null) save() }

    @JvmStatic fun dyeFor(stack: ItemStack): Int? {
        if (!hasAny()) return null
        val uuid = ItemTools.getUuid(stack) ?: return null
        getAnimatedDye(uuid)?.let { return ARGB.opaque(AnimatedDyeAnimator.colorFor(uuid, it)) }
        return getDyeColor(uuid)?.let { ARGB.opaque(it) }
    }

    @JvmStatic fun getArmorTrim(uuid: String): ArmorTrimId? = data.armorTrims[uuid] ?: remote.armorTrims[uuid]
    @JvmStatic fun setArmorTrim(uuid: String, trim: ArmorTrimId) { data.armorTrims[uuid] = trim; save() }
    @JvmStatic fun removeArmorTrim(uuid: String) { if (data.armorTrims.remove(uuid) != null) save() }

    @JvmStatic fun getItemName(uuid: String): String? = data.itemNames[uuid] ?: remote.itemNames[uuid]

    private val parsedNames = HashMap<String, net.minecraft.network.chat.MutableComponent>()

    @JvmStatic
    fun parsedItemName(uuid: String): net.minecraft.network.chat.MutableComponent? {
        val name = data.itemNames[uuid] ?: remote.itemNames[uuid] ?: return null
        if (parsedNames.size > 256) parsedNames.clear()
        return parsedNames.getOrPut(name) { fishmod.utils.data.LegacyFormatting.parse(name) }.copy()
    }
    @JvmStatic fun setItemName(uuid: String, name: String) { data.itemNames[uuid] = name; save() }
    @JvmStatic fun removeItemName(uuid: String) { if (data.itemNames.remove(uuid) != null) save() }

    @JvmStatic fun getModelId(uuid: String): String? = data.modelIds[uuid] ?: remote.modelIds[uuid]
    @JvmStatic fun setModelId(uuid: String, id: String) { data.modelIds[uuid] = id; save() }
    @JvmStatic fun removeModelId(uuid: String) { if (data.modelIds.remove(uuid) != null) save() }

    private fun load() {
        val file = File(FILE_PATH)
        if (!file.exists()) return
        try {
            FileReader(file).use { reader ->
                val type = object : TypeToken<Data>() {}.type
                val loaded: Data? = GSON.fromJson(reader, type)
                if (loaded != null) data = loaded
                else FishDiag.fail("ItemCustomizationStore.1", "item customization file parsed to null: $FILE_PATH")
            }
        } catch (e: Exception) {
            FishDiag.fail("ItemCustomizationStore.2", "failed to load item customization file $FILE_PATH", e)
            fishmod.utils.SafeFiles.quarantine(file, e)
        }
    }

    private fun save() {
        val json = FishDiag.guard("ItemCustomizationStore.3", "serialising item customization data failed") { GSON.toJson(data) } ?: return
        fishmod.utils.IoExecutor.execute {
            try { fishmod.utils.SafeFiles.writeAtomic(File(FILE_PATH), json) } catch (e: Exception) { FishDiag.fail("ItemCustomizationStore.4", "writing item customization file failed", e) }
        }
    }
}
