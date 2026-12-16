package fishmod.features.party.finder

import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.mojang.brigadier.arguments.StringArgumentType
import fishmod.compat.showScreen
import fishmod.cosmetic.CosmeticLive
import fishmod.features.party.PartyFinder
import fishmod.utils.ChatQueue
import fishmod.utils.FishMsg
import fishmod.utils.FishProxy
import fishmod.utils.FishUtil
import fishmod.utils.TickScheduler
import fishmod.utils.config.values.FishSettings
import fishmod.utils.data.PartyTools
import fishmod.utils.debug.FishDiag
import fishmod.utils.events.FishEvents
import fishmod.utils.events.chatPlain
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback
import net.fabricmc.fabric.api.client.command.v2.ClientCommands
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents
import net.minecraft.client.Minecraft
import net.minecraft.network.chat.ClickEvent
import net.minecraft.network.chat.Component
import net.minecraft.sounds.SoundEvents

class Leader(val uuid: String = "", val name: String = "")

class Listing(
    val id: String = "", val act: String = "", val leader: Leader = Leader(),
    val mode: String = "", val tier: Int? = null, val pricePerBoss: Long? = null,
    val need: List<String> = emptyList(), val members: Int = 1, val max: Int = 0, val note: String = "",
    val rules: List<Rule> = emptyList(), val autoKick: Boolean = false, val autoAccept: Boolean = false,
    val created: Long = 0, val refreshed: Long = 0,
)

object Finder {
    private val GSON = Gson()
    private const val REFRESH_MS = 120_000L
    private const val ANSWER_WAIT_MS = 60_000L
    private const val LEAD = "(?m)^[\\s\\u00A0\\u200B-\\u200D\\uFEFF]*"
    private val PF_JOIN = Regex(LEAD + "Party Finder > (\\w{1,16}) joined the (?:dungeon )?group!(?: \\((\\w+) Level \\d+\\))?")
    private val PARTY_JOIN = Regex(LEAD + "(?:\\[[^]]+]\\s+)?(\\w{1,16}) joined the party\\.$")
    private val INVITED = Regex(LEAD + "(?:\\[[^]]+]\\s+)?(\\w{1,16}) has invited you to join their party!")
    private val JOINED = Regex(LEAD + "You have joined (?:\\[[^]]+]\\s+)?(\\w{1,16})'s? party!")
    private val LEFT = Regex(LEAD + "(?:You left the party\\.|You have been kicked from the party|(?:\\[[^]]+]\\s+)?\\w{1,16} has disbanded the party|The party was disbanded)")
    private val NAME = Regex("\\w{1,16}")

    val listings = LinkedHashMap<String, Listing>()
    var mine: Listing? = null; private set
    var status = ""; private set
    var statusAt = 0L; private set
    val viewing = HashSet<String>()
    private val fetching = HashSet<String>()
    private var subKey = ""
    private var lastRefresh = 0L
    private var lastPartyCheck = 0L
    private var patchRetryAt = 0L
    var requested: Listing? = null; private set
    private var requestedAt = 0L
    private var inviteFrom: String? = null
    private var inviteUntil = 0L
    private var acceptAt = 0L
    private var refreshedAfterAccept = false
    var joinedLeader: String? = null; private set
    private val pendingReqs = LinkedHashMap<String, String>()
    private val recentJoins = HashMap<String, Long>()

    fun me(): String = FishProxy.caller()
    fun myName(): String = Minecraft.getInstance().user.name
    fun wantsLive(): Boolean = FishSettings.finderEnabled && (viewing.isNotEmpty() || mine != null || requested != null)
    fun ownsAutoKick(): Boolean = mine?.let { it.autoKick && it.act == "dungeons" } == true
    fun inFoundParty(): Boolean = joinedLeader != null && PartyTools.isInParty()

    private fun say(s: String) = FishMsg.send("§9Finder §7> $s")

    fun setStatus(s: String) { status = s; statusAt = System.currentTimeMillis() }

    @JvmStatic
    fun init() {
        ClientTickEvents.END_CLIENT_TICK.register { mc -> if (mc.player != null) FishDiag.guard("Finder.1", "finder tick failed") { tick() } }
        FishEvents.chat.register { text ->
            val plain = text.chatPlain
            Minecraft.getInstance().execute { FishDiag.guard("Finder.2", "finder chat handler failed") { onChat(plain) } }
            false
        }
        FishEvents.worldChange.register { recentJoins.clear(); false }
        ClientPlayConnectionEvents.DISCONNECT.register { _, _ -> Minecraft.getInstance().execute { resetTransient() } }
        ClientCommandRegistrationCallback.EVENT.register { d, _ ->
            val uuidArg = { verdict: Boolean ->
                ClientCommands.argument("uuid", StringArgumentType.word()).executes { answer(StringArgumentType.getString(it, "uuid"), verdict); 1 }
            }
            d.register(ClientCommands.literal("fm").then(ClientCommands.literal("finder")
                .executes { open(null); 1 }
                .then(ClientCommands.literal("accept").then(uuidArg(true)))
                .then(ClientCommands.literal("deny").then(uuidArg(false)))
                .then(ClientCommands.argument("act", StringArgumentType.word()).executes { open(StringArgumentType.getString(it, "act")); 1 })))
            d.register(ClientCommands.literal("fm").then(ClientCommands.literal("pf")
                .executes { open(null, "dungeons"); 1 }
                .then(ClientCommands.argument("act", StringArgumentType.word()).executes { open(StringArgumentType.getString(it, "act")); 1 })))
        }
    }

    fun open(act: String?, fallback: String = "fishing") {
        if (!FishSettings.finderEnabled) { say("§cFinder is off (FishMod menu, Party)."); return }
        val a = act?.let { id -> FinderRegistry.data.acts.firstOrNull { it.id.equals(id, true) || it.label.equals(id, true) } }
        if (act != null && a == null) say("§7unknown activity §f$act§7, try: ${FinderRegistry.data.acts.joinToString(", ") { it.id }}")
        val mc = Minecraft.getInstance()
        mc.schedule { mc.showScreen(FinderScreen(a?.id ?: mine?.act ?: fallback)) }
    }

    private fun tick() {
        val now = System.currentTimeMillis()
        syncSub()
        if (!FishSettings.finderEnabled) { delist("Finder is off"); resetTransient(); return }
        requested?.let { r ->
            if (acceptAt > 0L && now - acceptAt > 2_000L) {
                if (!refreshedAfterAccept) { refreshedAfterAccept = true; PartyTools.forceRefresh() }
                if (PartyTools.leader()?.toString()?.replace("-", "") == r.leader.uuid) joined(r.leader.name)
                else if (now - acceptAt > 15_000L) { requested = null; acceptAt = 0L; setStatus("§7Couldn't confirm you joined ${r.leader.name}") }
            } else if (acceptAt == 0L && inviteFrom == null && now - requestedAt > ANSWER_WAIT_MS) { requested = null; setStatus("§7No answer from ${r.leader.name}") }
        }
        if (inviteFrom != null && now > inviteUntil) { inviteFrom = null; requested = null; setStatus("§7The invite never came") }
        val m = mine ?: return
        if (now - lastPartyCheck >= 2_000L && PartyTools.hasInfo()) {
            lastPartyCheck = now
            val inParty = PartyTools.isInParty()
            if (inParty && !PartyTools.amLeader()) { delist("you're not the party leader"); return }
            val members = if (inParty) PartyTools.getMemberUuids().size.coerceAtLeast(1) else 1
            if (members >= m.max && FishSettings.finderDelistWhenFull) { delist("party full"); return }
            if (members != m.members && now >= patchRetryAt) { lastRefresh = now; patch(JsonObject().apply { addProperty("members", members) }); return }
        }
        if (now - lastRefresh >= REFRESH_MS && now >= patchRetryAt) { lastRefresh = now; patch(JsonObject().apply { addProperty("refresh", true) }) }
    }

    private fun syncSub() {
        if (!wantsLive()) { subKey = ""; return }
        val acts = (viewing + listOfNotNull(mine?.act)).sorted()
        val token = FishProxy.currentAuth() ?: ""
        val key = "${CosmeticLive.socketGen}|${acts.joinToString(",")}|$token"
        if (key == subKey) return
        val msg = JsonObject().apply {
            addProperty("t", "finder.sub")
            add("acts", JsonArray().apply { acts.forEach { add(it) } })
            addProperty("auth", token)
        }
        if (CosmeticLive.sendText(msg.toString())) subKey = key
    }

    private fun call(method: String, path: String, body: JsonObject?, cb: (Int, JsonObject?) -> Unit) {
        FishProxy.sendAuthed(method, path, body, 10).whenComplete { r, _ ->
            val code = r?.statusCode() ?: 0
            val json = try { r?.body()?.let { JsonParser.parseString(it) }?.takeIf { it.isJsonObject }?.asJsonObject } catch (_: Exception) { null }
            Minecraft.getInstance().execute { FishDiag.guard("Finder.4", "finder $method $path callback failed") { cb(code, json) } }
        }
    }

    private fun ok(code: Int, j: JsonObject?): Boolean = code == 200 && j?.get("success")?.asBoolean == true

    private fun why(code: Int, j: JsonObject?): String = when (code) {
        0 -> "Can't reach FishMod server"
        401 -> "Not signed in to FishMod yet, try again in a moment"
        429 -> "Too many requests, wait a minute"
        else -> j?.get("cause")?.asString?.let { c -> j.get("field")?.asString?.let { "$c ($it)" } ?: c } ?: "HTTP $code"
    }

    private fun parse(el: JsonElement?): Listing? =
        try { el?.takeIf { it.isJsonObject }?.let { GSON.fromJson(it, Listing::class.java) } } catch (e: Exception) { FishDiag.fail("Finder.5", "bad listing json", e); null }

    private fun store(l: Listing) {
        listings[l.id] = l
        if (l.leader.uuid == me()) mine = l
    }

    private fun forget(id: String) {
        listings.remove(id)
        if (mine?.id == id) mine = null
    }

    fun isFetching(act: String): Boolean = act in fetching

    fun fetch(act: String) {
        if (!fetching.add(act)) return
        call("GET", "/finder/listings?act=$act", null) { code, j ->
            fetching.remove(act)
            if (!ok(code, j)) { setStatus("§c" + why(code, j)); return@call }
            listings.values.removeIf { it.act == act }
            j?.getAsJsonArray("listings")?.forEach { el -> parse(el)?.let(::store) }
        }
    }

    fun body(l: Listing): JsonObject = GSON.toJsonTree(l).asJsonObject.apply {
        remove("id"); remove("leader"); remove("created"); remove("refreshed")
    }

    fun post(draft: Listing, done: (Boolean) -> Unit) {
        call("POST", "/finder/listings", body(draft)) { code, j ->
            if (!ok(code, j)) { setStatus("§c" + why(code, j)); done(false); return@call }
            mine?.let { listings.remove(it.id) }
            parse(j?.get("listing"))?.let { store(it); mine = it }
            lastRefresh = System.currentTimeMillis()
            setStatus("§aListed")
            done(true)
        }
    }

    private fun patch(body: JsonObject) {
        val m = mine ?: return
        call("PATCH", "/finder/listings/${m.id}", body) { code, j ->
            if (code == 404) { forget(m.id); say("§7your listing expired"); return@call }
            if (ok(code, j)) parse(j?.get("listing"))?.let(::store)
            else { patchRetryAt = System.currentTimeMillis() + 30_000L; setStatus("§c" + why(code, j)) }
        }
    }

    fun delist(reason: String?) {
        val m = mine ?: return
        forget(m.id)
        pendingReqs.clear()
        call("DELETE", "/finder/listings/${m.id}", null) { _, _ -> }
        if (reason != null) say("§7delisted: $reason")
    }

    fun receive(root: JsonObject) {
        Minecraft.getInstance().execute { FishDiag.guard("Finder.3", "finder live message failed") { onLive(root) } }
    }

    private fun onLive(root: JsonObject) {
        when (root.get("t")?.asString) {
            "finder.upsert" -> parse(root.get("listing"))?.let(::store)
            "finder.remove" -> root.get("id")?.asString?.let(::forget)
            "finder.joinReq" -> {
                val id = root.get("listingId")?.asString ?: return
                val from = root.get("from")?.takeIf { it.isJsonObject }?.let { GSON.fromJson(it, Leader::class.java) } ?: return
                onJoinReq(id, from)
            }
            "finder.joinRes" -> {
                val id = root.get("listingId")?.asString ?: return
                val leader = root.get("leader")?.takeIf { it.isJsonObject }?.let { GSON.fromJson(it, Leader::class.java) }
                onJoinRes(id, root.get("accept")?.asBoolean == true, leader)
            }
        }
    }

    fun myChecks(l: Listing): List<RuleEngine.Check>? {
        val name = myName()
        if (!PlayerData.known(name)) {
            if (!PlayerData.isLoading(name)) PlayerData.get(name) {}
            return null
        }
        val checks = RuleEngine.evaluateAll(l.rules, PlayerData.cached(name), l.mode)
        val cls = PartyFinder.myClass()
        if (l.act != "dungeons" || l.need.isEmpty() || cls == null || cls in l.need) return checks
        return checks + RuleEngine.Check(RuleEngine.State.FAIL, "Class", "you're $cls, wants ${l.need.joinToString(", ")}")
    }

    fun requestJoin(l: Listing) {
        val c = myChecks(l) ?: run { setStatus("§7Loading your stats..."); return }
        if (!RuleEngine.passes(c)) { setStatus("§c" + c.filter { !it.ok }.joinToString(", ") { it.detail }); return }
        if (PartyTools.isInParty()) { setStatus("§cLeave your party first"); return }
        call("POST", "/finder/listings/${l.id}/join", JsonObject()) { code, j ->
            if (!ok(code, j)) { setStatus("§c" + why(code, j)); return@call }
            requested = l
            requestedAt = System.currentTimeMillis()
            setStatus("§7Asked ${l.leader.name} to join...")
        }
    }

    private fun onJoinRes(listingId: String, accept: Boolean, leader: Leader?) {
        val r = requested ?: return
        if (r.id != listingId) return
        if (!accept) { requested = null; setStatus("§c${r.leader.name} said no"); say("§c${r.leader.name} declined your request"); return }
        inviteFrom = leader?.name ?: r.leader.name
        inviteUntil = System.currentTimeMillis() + ANSWER_WAIT_MS
        setStatus("§aAccepted, waiting for the invite...")
    }

    fun leaveParty() {
        ChatQueue.enqueue("p leave")
        joinedLeader = null
    }

    private fun resetTransient() {
        requested = null
        inviteFrom = null
        acceptAt = 0L
        joinedLeader = null
        pendingReqs.clear()
    }

    private fun onChat(plain: String) {
        if (!FishSettings.finderEnabled) return
        val now = System.currentTimeMillis()
        inviteFrom?.let { from ->
            val m = INVITED.find(plain)
            if (m != null && m.groupValues[1].equals(from, true) && now < inviteUntil) {
                inviteFrom = null
                acceptAt = now
                refreshedAfterAccept = false
                ChatQueue.enqueue("p accept ${m.groupValues[1]}")
            }
        }
        JOINED.find(plain)?.let { m ->
            val r = requested
            if (r != null && r.leader.name.equals(m.groupValues[1], true)) joined(m.groupValues[1])
        }
        if (joinedLeader != null && LEFT.containsMatchIn(plain)) joinedLeader = null
        val l = mine
        if (l != null && (PARTY_JOIN.containsMatchIn(plain) || fishmod.features.dungeon.DungeonRequeue.BREAKUP.matcher(plain.trim()).find())) {
            TickScheduler.scheduleTask({ PartyTools.forceRefresh() }, 10)
        }
        if (l != null && l.autoKick) {
            val pf = if (l.act == "dungeons" || l.act == "kuudra") PF_JOIN.find(plain) else null
            val pj = PARTY_JOIN.find(plain)
            if (pf != null) autoKick(pf.groupValues[1], pf.groupValues[2])
            else if (pj != null) autoKick(pj.groupValues[1], "")
        }
    }

    private fun joined(leader: String) {
        joinedLeader = leader
        requested = null
        inviteFrom = null
        acceptAt = 0L
        setStatus("§aJoined $leader's party")
    }

    private fun whitelisted(name: String): Boolean =
        FishSettings.finderWhitelist.split(',', ' ', ';').any { it.isNotBlank() && it.trim().equals(name, true) }

    private fun autoKick(name: String, cls: String, retry: Boolean = true) {
        if (name.equals(myName(), true) || whitelisted(name)) return
        if (retry) {
            val key = name.lowercase()
            val now = System.currentTimeMillis()
            if ((recentJoins[key] ?: 0L) > now - 3_000L) return
            recentJoins[key] = now
        }
        if (!PartyTools.amLeader()) {
            if (retry) { PartyTools.forceRefresh(); TickScheduler.scheduleTask({ autoKick(name, cls, false) }, 20) }
            return
        }
        PlayerData.get(name) { facts ->
            val l = mine ?: return@get
            if (!l.autoKick) return@get
            if (facts == null && l.rules.isNotEmpty()) say("§7couldn't look up §e$name§7, not kicking for rules")
            val reasons = RuleEngine.failures(RuleEngine.evaluateAll(l.rules, facts, l.mode)).toMutableList()
            if (l.act == "dungeons" && cls in FinderRegistry.data.classes && l.need.isNotEmpty() && cls !in l.need) reasons.add("$cls not wanted")
            if (reasons.isNotEmpty()) PartyFinder.kick(name, reasons)
        }
    }

    private fun onJoinReq(listingId: String, from: Leader) {
        val m = mine ?: return
        if (m.id != listingId || !from.uuid.matches(Regex("[0-9a-f]{32}")) || !from.name.matches(NAME)) return
        PlayerData.get(from.name) { facts ->
            val l = mine ?: return@get
            if (l.max > 0 && l.members >= l.max) { respond(from.uuid, false); say("§7denied §e${from.name}§7: party full"); return@get }
            val checks = RuleEngine.evaluateAll(l.rules, facts, l.mode)
            if (!RuleEngine.passes(checks)) {
                respond(from.uuid, false)
                say("§7denied §e${from.name}§7: §f${checks.filter { !it.ok }.joinToString(", ") { it.detail }}")
                return@get
            }
            if (l.autoAccept) { invite(from); return@get }
            pendingReqs[from.uuid] = from.name
            if (FishSettings.finderNotifyJoinReq) FishUtil.sendSound2D(SoundEvents.EXPERIENCE_ORB_PICKUP, 0.8f, 1.6f)
            FishMsg.send(Component.literal("§9Finder §7> §e${from.name} §7wants to join §a(all rules pass) ")
                .append(button("§a[Accept]", "/fm finder accept ${from.uuid}"))
                .append(Component.literal(" "))
                .append(button("§c[Deny]", "/fm finder deny ${from.uuid}")))
        }
    }

    private fun button(text: String, cmd: String): Component =
        Component.literal(text).withStyle { it.withClickEvent(ClickEvent.RunCommand(cmd)) }

    private fun answer(uuid: String, accept: Boolean) {
        val name = pendingReqs.remove(uuid) ?: run { say("§7that request is gone"); return }
        if (accept) invite(Leader(uuid, name)) else respond(uuid, false)
    }

    private fun invite(who: Leader) {
        ChatQueue.enqueue("p invite ${who.name}")
        respond(who.uuid, true)
        say("§ainvited §e${who.name}")
    }

    private fun respond(uuid: String, accept: Boolean) {
        val m = mine ?: return
        call("POST", "/finder/listings/${m.id}/join/$uuid", JsonObject().apply { addProperty("accept", accept) }) { code, j ->
            if (!ok(code, j)) setStatus("§c" + why(code, j))
        }
    }
}
