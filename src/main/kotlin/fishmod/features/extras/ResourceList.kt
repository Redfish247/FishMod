package fishmod.features.extras

import fishmod.features.FishHudEditor
import fishmod.features.hud.RecipeViewer
import fishmod.utils.FishUtil
import fishmod.utils.config.FishConfig
import fishmod.utils.data.ItemTools
import fishmod.utils.debug.FishDiag
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback
import net.fabricmc.fabric.api.client.command.v2.ClientCommands
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.network.chat.Component
import net.minecraft.resources.Identifier
import fishmod.features.extras.ExtrasSettings as S

object ResourceList {
    private const val SEP = "\n"

    fun init() {
        ClientCommandRegistrationCallback.EVENT.register { d, _ ->
            d.register(ClientCommands.literal("fmresources")
                .executes { list(); 1 }
                .then(ClientCommands.literal("clear").executes { save(emptyMap()); list(); 1 }))
        }
        FishHudEditor.register("Resources List", { S.resourceHudX }, { S.resourceHudX = it }, { S.resourceHudY }, { S.resourceHudY = it }, 140, 50,
            { S.resourceHudScale }, { S.resourceHudScale = it })
        fishmod.features.HudPreview.register("Resources List") {
            val l = lines().ifEmpty { listOf("§eExample Item §7x4", " §f12§7/64 Example Material") }
            val f = Minecraft.getInstance().font
            fishmod.features.HudExample(maxOf(f.width("Resources"), l.maxOf { f.width(it) }), fishmod.features.HudPreview.textHeight(l.size + 1)) { ctx -> draw(ctx, l) }
        }
        fishmod.utils.rendering.FishHudLayer.addLast(Identifier.fromNamespaceAndPath("fishmod", "resource_hud")) { ctx, _ ->
            try { if (!FishHudEditor.isOpen()) render(ctx) } catch (t: Throwable) { FishDiag.fail("ResourceList.1", "resource hud render failed", t) }
        }
    }

    fun items(): Map<String, Int> = S.resourceItems.split(SEP).mapNotNull { l ->
        val i = l.lastIndexOf('|')
        if (i <= 0) null else l.substring(i + 1).toIntOrNull()?.let { l.substring(0, i) to it }
    }.toMap()

    fun add(id: String, qty: Int) {
        val m = items().toMutableMap()
        m.merge(id, qty, Int::plus)
        save(m)
        FishUtil.addChatMessage(Component.literal("§7Added §e${qty}x §f${RecipeViewer.clean(RecipeViewer.displayName(id))} §7to resources list."))
        if (!S.resourceHud) FishUtil.addChatMessage(Component.literal("§7Resources List HUD is off in the Extras tab."))
    }

    private fun save(m: Map<String, Int>) {
        S.resourceItems = m.filterValues { it > 0 }.entries.joinToString(SEP) { "${it.key}|${it.value}" }
        runCatching { FishConfig.manager.save() }.onFailure { FishDiag.fail("ResourceList.2", "saving resources failed", it) }
    }

    private fun list() {
        val l = lines()
        if (l.isEmpty()) { FishUtil.addChatMessage(Component.literal("§7Resources list empty. Add items from the recipe viewer.")); return }
        l.forEach { FishUtil.addChatMessage(Component.literal(it)) }
    }

    private fun needed(): Map<String, Long> {
        val out = LinkedHashMap<String, Long>()
        for ((id, qty) in items()) {
            val r = RecipeViewer.recipesFor(id).firstOrNull()
            if (r == null) { out.merge(id, qty.toLong(), Long::plus); continue }
            val crafts = (qty + r.output.count.coerceAtLeast(1) - 1) / r.output.count.coerceAtLeast(1)
            r.inputs.filterNotNull().forEach { out.merge(it.id, it.count.toLong() * crafts, Long::plus) }
        }
        return out
    }

    private fun have(): Map<String, Long> {
        val inv = Minecraft.getInstance().player?.inventory ?: return emptyMap()
        val out = HashMap<String, Long>()
        for (i in 0 until inv.containerSize) {
            val s = inv.getItem(i)
            if (!s.isEmpty) ItemTools.getId(s)?.let { out.merge(it, s.count.toLong(), Long::plus) }
        }
        return out
    }

    private fun lines(): List<String> {
        val targets = items()
        if (targets.isEmpty()) return emptyList()
        val have = have()
        val out = ArrayList<String>()
        targets.forEach { (id, q) -> out.add("§e${RecipeViewer.clean(RecipeViewer.displayName(id))} §7x$q") }
        needed().forEach { (id, n) ->
            val h = have[id] ?: 0
            out.add(" ${if (h >= n) "§a" else "§f"}${"%,d".format(minOf(h, n))}§7/${"%,d".format(n)} ${RecipeViewer.clean(RecipeViewer.displayName(id))}")
        }
        return out
    }

    private fun draw(ctx: GuiGraphicsExtractor, l: List<String>) {
        val f = Minecraft.getInstance().font
        ctx.text(f, Component.literal("Resources"), 0, 0, S.resourceHudTitleColor, true)
        l.forEachIndexed { i, s -> ctx.text(f, Component.literal(s), 0, (i + 1) * 10, S.resourceHudColor, true) }
    }

    private fun render(ctx: GuiGraphicsExtractor) {
        if (!S.resourceHud) return
        val l = lines()
        if (l.isEmpty()) return
        val sc = S.resourceHudScale.toFloat()
        ctx.pose().pushMatrix()
        try {
            ctx.pose().translate(S.resourceHudX.toFloat(), S.resourceHudY.toFloat())
            ctx.pose().scale(sc, sc)
            draw(ctx, l)
        } finally {
            ctx.pose().popMatrix()
        }
    }
}
