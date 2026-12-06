package fishmod.features.mining

import fishmod.compat.showScreen
import com.google.gson.GsonBuilder
import com.google.gson.JsonParser
import com.google.gson.reflect.TypeToken
import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import fishmod.utils.FishUtil
import fishmod.utils.debug.FishDiag
import fishmod.utils.rendering.FishDraw
import fishmod.utils.rendering.RenderHooks
import net.fabricmc.fabric.api.client.command.v2.ClientCommands
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents
import net.fabricmc.loader.api.FabricLoader
import net.minecraft.client.Minecraft
import net.minecraft.core.BlockPos
import net.minecraft.network.chat.Component
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import java.nio.file.Files
import fishmod.features.mining.MiningSettings as S

object OrderedWaypoints {
    class Route(var name: String, var area: String = "", var ordered: Boolean = true, var points: MutableList<IntArray> = mutableListOf(), var names: MutableList<String>? = null, var noLoop: Boolean = false) {
        fun nameAt(i: Int) = names?.getOrNull(i).orEmpty()
        fun label(i: Int) = nameAt(i).ifBlank { "#${i + 1}" }
    }

    fun removePoint(r: Route, i: Int) {
        if (i !in r.points.indices) return
        r.points.removeAt(i); r.names?.let { if (i < it.size) it.removeAt(i) }
        if (r === active && index > i) index--
        if (r === active && index >= r.points.size) index = 0
        save()
    }

    fun setName(r: Route, i: Int, name: String) {
        if (i !in r.points.indices) return
        val n = r.names ?: mutableListOf<String>().also { r.names = it }
        while (n.size < r.points.size) n.add("")
        n[i] = name.trim(); save()
    }

    fun goTo(r: Route, i: Int) { if (r === active && i in r.points.indices) index = i }

    var index = 0
        set(v) { field = v; finished = false }
    private val gson = GsonBuilder().setPrettyPrinting().create()
    private val file get() = FabricLoader.getInstance().configDir.resolve("FishMod").resolve("waypoint-routes.json")
    var routes: MutableList<Route> = mutableListOf()
        private set
    var active: Route? = null
        private set
    private var lastArea = ""

    private fun load() {
        routes = try {
            if (Files.exists(file)) gson.fromJson(Files.readString(file), object : TypeToken<MutableList<Route>>() {}.type) ?: mutableListOf() else mutableListOf()
        } catch (_: Exception) { mutableListOf() }
        val ago = Regex("""\s*\(\S+s ago\)$""")
        routes.forEach { it.area = it.area.replace(ago, ""); it.name = it.name.replace(ago, "") }
        if (S.routePoints.isNotBlank() && !Files.exists(file)) {
            val old = S.routePoints.split(';').mapNotNull { p -> p.split(',').mapNotNull { it.trim().toIntOrNull() }.takeIf { it.size == 3 }?.toIntArray() }
            if (old.isNotEmpty()) routes.add(Route(unique("Old Route"), points = old.toMutableList()))
            S.routePoints = ""
            save()
        }
    }

    private fun save() = try {
        Files.createDirectories(file.parent); Files.writeString(file, gson.toJson(routes))
    } catch (e: Exception) { msg("§cSave failed: ${e.message}") }

    private fun area(): String = try { fishmod.utils.SkyblockLocation.getCurrentLocation().label } catch (_: Throwable) { "" }
    private fun here(r: Route) = r.area.isBlank() || r.area == lastArea
    private fun unique(base: String): String { var n = base; var i = 2; while (routes.any { it.name.equals(n, true) }) n = "$base ${i++}"; return n }
    private fun find(name: String) = routes.firstOrNull { it.name.equals(name, true) }

    fun points(): List<BlockPos> = active?.points?.map { BlockPos(it[0], it[1], it[2]) } ?: emptyList()

    private fun editable(): Route {
        active?.let { return it }
        val r = Route(unique(area().ifBlank { "Route" }), area())
        routes.add(r); active = r; index = 0
        return r
    }

    fun addHere(quiet: Boolean = false) {
        val p = Minecraft.getInstance().player ?: return
        val b = p.blockPosition().below()
        val r = editable()
        r.points.add(intArrayOf(b.x, b.y, b.z)); save()
        if (!quiet) msg("Added point ${r.points.size} to ${r.name}: ${b.x} ${b.y} ${b.z}")
    }

    private const val RECORD_STEP = 4.0
    private const val CLOSE_RADIUS = 5.0
    var recording = false
        private set
    var finished = false
        private set
    private var leftStart = false

    fun startRecording(name: String?) {
        val r = Route(unique(name ?: area().ifBlank { "Route" }), area())
        routes.add(r); active = r; index = 0
        recording = true; leftStart = false
        addHere(true)
        msg("Recording ${r.name}. Come back to the start to finish a loop, or /fm routes stop (or the route browser) for a one-way route.")
    }

    fun stopRecording() {
        if (!recording) { msg("Not recording"); return }
        recording = false
        val r = active ?: return
        val pts = points()
        val closed = pts.size >= 4 && Vec3.atCenterOf(pts.last()).distanceTo(Vec3.atCenterOf(pts.first())) <= CLOSE_RADIUS
        if (closed) r.points.removeAt(r.points.size - 1)
        r.noLoop = !closed
        index = 0; save()
        msg("Recorded ${r.points.size} points as ${if (closed) "a loop" else "a one-way route"}")
    }

    fun toggleLoop(r: Route) { r.noLoop = !r.noLoop; if (r === active) index = index; save() }

    private fun recordTick(p: net.minecraft.world.entity.player.Player) {
        if (!p.onGround()) return
        val pts = points()
        val last = pts.lastOrNull() ?: run { addHere(true); return }
        val here = Vec3.atCenterOf(p.blockPosition().below())
        val dStart = here.distanceTo(Vec3.atCenterOf(pts.first()))
        if (dStart > RECORD_STEP * 2) leftStart = true
        if (leftStart && pts.size >= 3 && dStart <= 2.0) { addHere(true); stopRecording(); return }
        if (here.distanceTo(Vec3.atCenterOf(last)) >= RECORD_STEP) addHere(true)
    }

    fun removeLast() { active?.let { removePoint(it, it.points.size - 1) }; index = 0 }
    fun clear() { active?.let { it.points.clear(); save() }; index = 0 }
    fun skip(n: Int) { val s = points().size; if (s > 0) index = Math.floorMod(index + n, s) }

    fun select(name: String) {
        val r = find(name) ?: run { msg("§cNo route '$name'"); return }
        active = r; index = 0; S.route = true
        msg("Loaded ${r.name} (${r.points.size} points${if (r.area.isNotBlank()) ", ${r.area}" else ""})")
    }

    fun delete(name: String) {
        val r = find(name) ?: run { msg("§cNo route '$name'"); return }
        routes.remove(r); if (active === r) { active = null; recording = false }; save(); msg("Deleted ${r.name}")
    }

    fun toggleFree(r: Route) { r.ordered = !r.ordered; save(); msg(if (r.ordered) "${r.name}: ordered" else "${r.name}: free (all points shown)") }
    fun toggleArea(r: Route) { r.area = if (r.area.isBlank()) area() else ""; save(); msg(if (r.area.isBlank()) "${r.name}: not tied to an area" else "${r.name}: auto-loads in ${r.area}") }
    fun rename(r: Route, name: String) { if (name.isNotBlank() && find(name) == null) { r.name = name; save() } }

    fun list() {
        if (routes.isEmpty()) { msg("No routes. /fm routes record <name> or /fm routes import <name>"); return }
        routes.forEach { msg("${if (it === active) "§a▶ " else "§7- "}§f${it.name} §7${it.points.size} pts${if (it.area.isNotBlank()) " · ${it.area}" else ""}${if (!it.ordered) " · free" else ""}") }
    }

    fun parse(text: String): List<IntArray> {
        val t = text.trim()
        if (t.startsWith("[")) return try {
            JsonParser.parseString(t).asJsonArray.mapNotNull { e ->
                val o = e.asJsonObject
                val label = o.getAsJsonObject("options")?.get("name")?.asString?.toIntOrNull()
                Triple(label, intArrayOf(o["x"].asDouble.toInt(), o["y"].asDouble.toInt(), o["z"].asDouble.toInt()), 0)
            }.sortedBy { it.first ?: Int.MAX_VALUE }.map { it.second }
        } catch (_: Exception) { emptyList() }
        return t.lines().mapNotNull { l ->
            Regex("-?\\d+").findAll(l).map { it.value.toInt() }.toList().takeIf { it.size >= 3 }?.let { intArrayOf(it[0], it[1], it[2]) }
        }
    }

    fun import(name: String?) {
        val pts = parse(Minecraft.getInstance().keyboardHandler.clipboard)
        if (pts.isEmpty()) { msg("§cClipboard has no waypoints (ColeWeight/Skytils JSON or x y z lines)"); return }
        val r = Route(unique(name ?: area().ifBlank { "Imported" }), area(), points = pts.toMutableList())
        routes.add(r); save(); select(r.name)
    }

    fun export() {
        val r = active ?: run { msg("§cNo route loaded"); return }
        val c = S.routeColor
        val arr = r.points.mapIndexed { i, p ->
            mapOf("x" to p[0], "y" to p[1], "z" to p[2], "r" to ((c shr 16) and 255) / 255.0, "g" to ((c shr 8) and 255) / 255.0, "b" to (c and 255) / 255.0, "options" to mapOf("name" to i + 1))
        }
        Minecraft.getInstance().keyboardHandler.clipboard = GsonBuilder().create().toJson(arr)
        msg("Copied ${r.name} (${r.points.size} points) to clipboard")
    }

    private fun msg(s: String) = Minecraft.getInstance().player?.sendSystemMessage(Component.literal("§b[Route] §f$s"))

    fun command(): LiteralArgumentBuilder<FabricClientCommandSource> {
        fun run(f: () -> Unit) = com.mojang.brigadier.Command<FabricClientCommandSource> { f(); 1 }
        fun c(n: String): LiteralArgumentBuilder<FabricClientCommandSource> = ClientCommands.literal(n)
        fun named(n: String, f: (String) -> Unit) = c(n).then(ClientCommands.argument("name", StringArgumentType.greedyString()).executes { x -> f(StringArgumentType.getString(x, "name")); 1 })
        return c("routes")
            .executes(run { msg("${active?.name ?: "No route"}: ${points().size} points, at #${index + 1}. /fm routes list|load|record|import|export|add|remove|skip|back|restart|clear|free|area|delete|toggle") })
            .then(c("list").executes(run(::list)))
            .then(named("load", ::select))
            .then(named("delete", ::delete))
            .then(c("record").executes(run { startRecording(null) }).then(ClientCommands.argument("name", StringArgumentType.greedyString()).executes { x -> startRecording(StringArgumentType.getString(x, "name")); 1 }))
            .then(c("stop").executes(run(::stopRecording)))
            .then(c("import").executes(run { import(null) }).then(ClientCommands.argument("name", StringArgumentType.greedyString()).executes { x -> import(StringArgumentType.getString(x, "name")); 1 }))
            .then(c("export").executes(run(::export)))
            .then(c("add").executes(run { addHere() }))
            .then(c("remove").executes(run(::removeLast)))
            .then(c("skip").executes(run { skip(1) }))
            .then(c("back").executes(run { skip(-1) }))
            .then(c("restart").executes(run { index = 0 }))
            .then(c("clear").executes(run(::clear)))
            .then(c("gui").executes(run { Minecraft.getInstance().let { mc -> mc.schedule { mc.showScreen(RouteBrowserScreen()) } } }))
            .then(c("loop").executes(run { active?.let { toggleLoop(it); msg(if (it.noLoop) "${it.name}: one-way" else "${it.name}: loops") } }))
            .then(c("free").executes(run { active?.let(::toggleFree) }))
            .then(c("area").executes(run { active?.let(::toggleArea) }))
            .then(c("toggle").executes(run { S.route = !S.route; msg(if (S.route) "On" else "Off") }))
    }

    fun init() {
        load()
        ClientTickEvents.END_CLIENT_TICK.register { mc ->
            active?.let { a -> if (routes.none { it === a }) { FishDiag.check(false, "OrderedWaypoints.1") { "loaded route '${a.name}' is not in the route list" }; active = null; recording = false } }
            if (recording) { mc.player?.let(::recordTick); return@register }
            val a = area()
            if (a != lastArea) {
                lastArea = a
                routes.firstOrNull { it.area.isNotBlank() && it.area == a }?.let { if (active !== it) { active = it; index = 0 } }
            }
            if (!S.route) return@register
            val p = mc.player ?: return@register
            val r = active ?: return@register
            if (!r.ordered || finished || !here(r)) return@register
            val pts = points()
            if (pts.isEmpty()) return@register
            if (index >= pts.size) index = 0
            if (p.position().distanceToSqr(Vec3.atCenterOf(pts[index])) <= S.routeRadius * S.routeRadius) {
                if (r.noLoop && index == pts.size - 1) {
                    finished = true
                    msg("${r.name} finished. /fm routes restart to run it again")
                    FishUtil.sendSound2D(net.minecraft.sounds.SoundEvents.PLAYER_LEVELUP, 1f, 1.2f)
                } else {
                    index = (index + 1) % pts.size
                    FishUtil.sendSound2D(net.minecraft.sounds.SoundEvents.EXPERIENCE_ORB_PICKUP, 1f, 1.5f)
                }
            }
        }
        RenderHooks.NO_DEPTH_FILLED.register { ctx, ps, vc ->
            if (!S.route) return@register
            val r = active ?: return@register
            if (!here(r)) return@register
            val pts = points()
            if (pts.isEmpty()) return@register
            val col = Mining.alpha(S.routeColor, 100)
            fun label(i: Int) = if (if (r.nameAt(i).isBlank()) S.routeShowNumbers else S.routeShowNames) FishDraw.renderText(ctx, ps, Component.literal(r.label(i)), pts[i].x + 0.5, pts[i].y + 1.6, pts[i].z + 0.5, 1.0f) else Unit
            if (!r.ordered || recording) {
                pts.forEachIndexed { n, p -> Mining.outline(ps, vc, AABB(p), col, 2f); FishDraw.fillBox(ps, vc, AABB(p), Mining.alpha(S.routeColor, 30)); label(n) }
                return@register
            }
            if (finished) return@register
            val i = index.coerceIn(0, pts.size - 1)
            val cur = pts[i]
            Mining.outline(ps, vc, AABB(cur), col, 3f)
            FishDraw.fillBox(ps, vc, AABB(cur), Mining.alpha(S.routeColor, 30))
            FishDraw.screenLine(ps, vc, Mining.lineStart(), Vec3.atCenterOf(cur), col, 2f)
            label(i)
            if (S.routeShowNext && pts.size > 1 && !(r.noLoop && i == pts.size - 1)) {
                val nx = (i + 1) % pts.size
                Mining.outline(ps, vc, AABB(pts[nx]), Mining.alpha(S.routeColor, 40), 1.5f)
                label(nx)
            }
        }
    }
}
