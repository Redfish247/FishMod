package fishmod.utils;

import fishmod.utils.config.values.FishSettings;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class HypixelApi {

    public static final long[] CATA_XP_TABLE = {
        0L, 50L, 125L, 235L, 395L, 625L, 955L, 1_425L, 2_095L, 3_045L,
        4_385L, 6_275L, 8_940L, 12_700L, 17_960L, 25_340L, 35_640L, 50_040L, 70_040L, 97_640L,
        135_640L, 188_140L, 259_640L, 356_640L, 488_640L, 668_640L, 911_640L, 1_239_640L, 1_684_640L, 2_284_640L,
        3_084_640L, 4_149_640L, 5_559_640L, 7_459_640L, 9_959_640L, 13_259_640L, 17_559_640L, 23_159_640L, 30_359_640L, 39_559_640L,
        51_559_640L, 66_559_640L, 85_559_640L, 109_559_640L, 139_559_640L, 177_559_640L, 225_559_640L, 285_559_640L, 360_559_640L, 453_559_640L,
        569_809_640L
    };

    public static final long XP_FOR_50 = CATA_XP_TABLE[50];

    private static final long[] SKILL_XP_PER_LEVEL = {
        0L,
        50L, 125L, 200L, 300L, 500L, 750L, 1_000L, 1_500L, 2_000L, 3_500L,
        5_000L, 7_500L, 10_000L, 15_000L, 20_000L, 30_000L, 50_000L, 75_000L, 100_000L, 200_000L,
        300_000L, 400_000L, 500_000L, 600_000L, 700_000L, 800_000L, 900_000L, 1_000_000L, 1_100_000L, 1_200_000L,
        1_300_000L, 1_400_000L, 1_500_000L, 1_600_000L, 1_700_000L, 1_800_000L, 1_900_000L, 2_000_000L, 2_100_000L, 2_200_000L,
        2_300_000L, 2_400_000L, 2_500_000L, 2_600_000L, 2_750_000L, 2_900_000L, 3_100_000L, 3_400_000L, 3_700_000L, 4_000_000L,
        4_300_000L, 4_600_000L, 4_900_000L, 5_200_000L, 5_500_000L, 5_800_000L, 6_100_000L, 6_400_000L, 6_700_000L, 7_000_000L
    };

    private static final long[] SKILL_XP_TABLE = new long[SKILL_XP_PER_LEVEL.length];
    static {
        long sum = 0;
        for (int i = 0; i < SKILL_XP_PER_LEVEL.length; i++) {
            sum += SKILL_XP_PER_LEVEL[i];
            SKILL_XP_TABLE[i] = sum;
        }
    }

    private static final String[] AVG_SKILLS = {
        "farming", "mining", "combat", "foraging", "fishing", "enchanting", "alchemy", "taming", "hunting", "carpentry"
    };
    private static final Map<String, Integer> SKILL_CAPS = Map.of(
        "farming", 60, "mining", 60, "combat", 60, "foraging", 57, "fishing", 50,
        "enchanting", 60, "alchemy", 50, "taming", 60, "hunting", 50, "carpentry", 50
    );

    public static double skillLevelFor(long xp, int cap) {
        int level = 0;
        for (int i = Math.min(cap, SKILL_XP_TABLE.length - 1); i >= 0; i--) {
            if (xp >= SKILL_XP_TABLE[i]) { level = i; break; }
        }
        if (level >= cap) return cap;
        long into = xp - SKILL_XP_TABLE[level];
        long need = SKILL_XP_PER_LEVEL[level + 1];
        double progress = need > 0 ? Math.min(1.0, (double) into / need) : 0.0;
        return level + progress;
    }

    public static final long CATA_OVERFLOW_XP_PER_LEVEL = 200_000_000L;

    private static final String PROXY_URL = "https://fishmod.dev";
    public static final String MOD_TOKEN = "fishmod123";

    private static String callerId() {
        var mc = Minecraft.getInstance();
        return (mc.player != null) ? mc.player.getUUID().toString().replace("-", "") : "";
    }

    private static HttpRequest.Builder proxy(String path, int timeoutSec) {
        return HttpRequest.newBuilder().uri(URI.create(PROXY_URL + path))
            .header("X-FishMod-Token", MOD_TOKEN).header("X-FishMod-Caller", callerId())
            .header("User-Agent", "Mozilla/5.0").timeout(Duration.ofSeconds(timeoutSec));
    }

    private static HttpRequest proxyGet(String path, int timeoutSec) {
        return proxy(path, timeoutSec).GET().build();
    }

    private static final CachingHttp HTTP = new CachingHttp();

    private static final class CachingHttp {
        private static final long OK_TTL_MS = 5 * 60 * 1000L;
        private static final long FAIL_TTL_MS = 60 * 1000L;
        private static final int MAX_ENTRIES = 16;

        private record Cached(HttpResponse<String> resp, long at) {}

        private final Map<String, Cached> cache = Collections.synchronizedMap(
            new java.util.LinkedHashMap<String, Cached>(32, 0.75f, true) {
                @Override protected boolean removeEldestEntry(Map.Entry<String, Cached> e) { return size() > MAX_ENTRIES; }
            });
        private final Map<String, CompletableFuture<HttpResponse<String>>> inFlight = new ConcurrentHashMap<>();

        private static boolean cacheable(HttpRequest req) {
            if (!"GET".equals(req.method())) return false;
            String u = req.uri().toString();
            return u.startsWith(PROXY_URL + "/skyblock/") || u.startsWith(PROXY_URL + "/networth");
        }

        private static final int MAX_CONCURRENT = 16;
        private int active = 0;
        private final java.util.ArrayDeque<Runnable> waiting = new java.util.ArrayDeque<>();

        private CompletableFuture<HttpResponse<String>> limited(HttpRequest req, HttpResponse.BodyHandler<String> handler) {
            CompletableFuture<HttpResponse<String>> out = new CompletableFuture<>();
            Runnable task = () -> {
                CompletableFuture<HttpResponse<String>> f;
                try { f = fishmod.utils.Http.sendAsync(req, handler); }
                catch (Throwable t) { release(); out.completeExceptionally(t); return; }
                f.whenComplete((r, t) -> {
                    release();
                    if (t != null) out.completeExceptionally(t); else out.complete(r);
                });
            };
            boolean runNow;
            synchronized (this) {
                runNow = active < MAX_CONCURRENT;
                if (runNow) active++; else waiting.add(task);
            }
            if (runNow) task.run();
            return out;
        }

        private void release() {
            Runnable next;
            synchronized (this) {
                next = waiting.poll();
                if (next == null) active--;
            }
            if (next != null) java.util.concurrent.ForkJoinPool.commonPool().execute(next);
        }

        CompletableFuture<HttpResponse<String>> sendAsync(HttpRequest req, HttpResponse.BodyHandler<String> handler) {
            if (!cacheable(req)) return limited(req, handler);
            String key = req.uri().toString();
            Cached c = cache.get(key);
            if (c != null) {
                boolean ok = c.resp.statusCode() >= 200 && c.resp.statusCode() < 300;
                if (System.currentTimeMillis() - c.at < (ok ? OK_TTL_MS : FAIL_TTL_MS)) return CompletableFuture.completedFuture(c.resp);
                cache.remove(key);
            }
            CompletableFuture<HttpResponse<String>> f = new CompletableFuture<>();
            CompletableFuture<HttpResponse<String>> existing = inFlight.putIfAbsent(key, f);
            if (existing != null) return existing;
            limited(req, handler).whenComplete((r, t) -> {
                if (r != null) cache.put(key, new Cached(r, System.currentTimeMillis()));
                inFlight.remove(key, f);
                if (t != null) f.completeExceptionally(t); else f.complete(r);
            });
            return f;
        }

        HttpResponse<String> send(HttpRequest req, HttpResponse.BodyHandler<String> handler) throws java.io.IOException, InterruptedException {
            try {
                return sendAsync(req, handler).get();
            } catch (java.util.concurrent.ExecutionException e) {
                Throwable cause = e.getCause();
                if (cause instanceof java.io.IOException io) throw io;
                throw new java.io.IOException(cause);
            }
        }
    }

    private static final java.util.concurrent.Executor API_EXECUTOR =
        java.util.concurrent.Executors.newFixedThreadPool(4, r -> {
            Thread t = new Thread(r, "FishMod-HypixelApi");
            t.setDaemon(true);
            return t;
        });

    private static final java.util.concurrent.Executor NETWORTH_EXECUTOR =
        java.util.concurrent.Executors.newFixedThreadPool(3, r -> {
            Thread t = new Thread(r, "FishMod-Networth");
            t.setDaemon(true);
            return t;
        });

    private static final Map<String, java.util.List<NetworthCallback>> networthInFlight = new ConcurrentHashMap<>();

    public  static final Map<String, String> uuidByName    = new ConcurrentHashMap<>();

    private static final long UUID_CACHE_TTL_MS = 24 * 60 * 60 * 1000L;
    private static final Map<String, Long> uuidCachedAt = new ConcurrentHashMap<>();
    private static volatile boolean uuidCacheLoaded = false;
    private static final java.util.concurrent.atomic.AtomicBoolean uuidSavePending = new java.util.concurrent.atomic.AtomicBoolean(false);

    private static String nameKey(String name) {
        return name == null ? "" : name.toLowerCase(java.util.Locale.ROOT);
    }

    public static String getCachedUuid(String name) {
        ensureUuidCacheLoaded();
        String k = nameKey(name);
        Long ts = uuidCachedAt.get(k);
        if (ts == null) return null;
        if (System.currentTimeMillis() - ts > UUID_CACHE_TTL_MS) {
            uuidByName.remove(k);
            uuidCachedAt.remove(k);
            return null;
        }
        return uuidByName.get(k);
    }

    public static void putUuid(String name, String uuid) {
        if (name == null || uuid == null || uuid.isEmpty()) return;
        ensureUuidCacheLoaded();
        String k = nameKey(name);
        uuidByName.put(k, uuid);
        uuidCachedAt.put(k, System.currentTimeMillis());
        scheduleUuidSave();
    }

    private static void ensureUuidCacheLoaded() {
        if (uuidCacheLoaded) return;
        loadUuidCache();
    }

    private static synchronized void loadUuidCache() {
        if (uuidCacheLoaded) return;
        try {
            var file = FabricLoader.getInstance().getConfigDir().resolve("fishmod_uuid_cache.json");
            if (Files.exists(file)) {
                JsonElement parsed;
                try { parsed = JsonParser.parseString(Files.readString(file)); } catch (Exception bad) { parsed = null; }
                if (parsed == null || !parsed.isJsonObject()) { Files.deleteIfExists(file); parsed = new JsonObject(); }
                JsonObject root = parsed.getAsJsonObject();
                JsonObject entries = root.has("entries") && root.get("entries").isJsonObject() ? root.getAsJsonObject("entries") : new JsonObject();
                long now = System.currentTimeMillis();
                for (Map.Entry<String, JsonElement> e : entries.entrySet()) {
                    try {
                        JsonObject o = e.getValue().getAsJsonObject();
                        long ts = o.get("ts").getAsLong();
                        if (now - ts > UUID_CACHE_TTL_MS) continue;
                        String uuid = o.get("uuid").getAsString();
                        if (uuid == null || uuid.isEmpty()) continue;
                        uuidByName.put(e.getKey(), uuid);
                        uuidCachedAt.put(e.getKey(), ts);
                    } catch (Exception ignored) {   }
                }
            }
        } catch (Exception ignored) { fishmod.utils.debug.FishDiag.fail("HypixelApi.2", "ensureUuidCacheLoaded failed", ignored);}
        try { Runtime.getRuntime().addShutdownHook(new Thread(HypixelApi::saveUuidCacheNow, "fishmod-uuid-cache-flush")); }
        catch (Exception ignored) { fishmod.utils.debug.FishDiag.fail("HypixelApi.3", "ensureUuidCacheLoaded failed", ignored);}
        uuidCacheLoaded = true;
    }

    private static void scheduleUuidSave() {
        if (!uuidSavePending.compareAndSet(false, true)) return;
        CompletableFuture.delayedExecutor(5, java.util.concurrent.TimeUnit.SECONDS)
            .execute(() -> { uuidSavePending.set(false); saveUuidCacheNow(); });
    }

    private static synchronized void saveUuidCacheNow() {
        try {
            var file = FabricLoader.getInstance().getConfigDir().resolve("fishmod_uuid_cache.json");
            JsonObject entries = new JsonObject();
            long now = System.currentTimeMillis();
            for (Map.Entry<String, Long> e : uuidCachedAt.entrySet()) {
                if (now - e.getValue() > UUID_CACHE_TTL_MS) {
                    uuidByName.remove(e.getKey());
                    uuidCachedAt.remove(e.getKey());
                    continue;
                }
                String uuid = uuidByName.get(e.getKey());
                if (uuid == null) continue;
                JsonObject o = new JsonObject();
                o.addProperty("uuid", uuid);
                o.addProperty("ts", e.getValue());
                entries.add(e.getKey(), o);
            }
            JsonObject root = new JsonObject();
            root.addProperty("version", 1);
            root.add("entries", entries);
            var tmp = file.resolveSibling("fishmod_uuid_cache.json.tmp");
            Files.writeString(tmp, root.toString());
            try {
                Files.move(tmp, file, java.nio.file.StandardCopyOption.ATOMIC_MOVE, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            } catch (java.nio.file.AtomicMoveNotSupportedException notAtomic) {
                Files.move(tmp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (Exception ignored) { fishmod.utils.debug.FishDiag.fail("HypixelApi.4", "saveUuidCacheNow failed", ignored);}
    }

    public static final String FAIL_NOT_FOUND = "not found";

    public static class DungeonData {
        public boolean failed;
        public String failReason;
        public long cataXp;
        public int  cataLevel;
        public long totalSecrets;
        public long totalRuns;
        public String secretAverage;
        public String skillAverage;
        public String selectedClass;
        public Map<String, Long> classXp = new HashMap<>();
        public String[] cataPbs    = new String[8];
        public String[] masterPbs  = new String[8];
        public long[]   cataTimes   = new long[8];
        public long[]   masterTimes = new long[8];
        public int      ragnarockChimera = -1;
        public String   termUltimate     = null;
        public int[]    armorStars       = null;
        public int[]    equipStars       = null;
        public int      magicalPower     = -1;
    }

    public static final Pattern STRIP_COLOR    = Pattern.compile("§.");
    private static final Pattern ULTIMATE_PAT   = Pattern.compile("Ultimate ([A-Za-z ]+?) ([IVX]+)$");
    private static final Pattern DIGITS_PAT     = Pattern.compile("\\d+");
    private static final Pattern VS_PAT         = Pattern.compile("[\\uFE00-\\uFE0F\\u200D]");
    private static final Pattern SCATHA_PAT     = Pattern.compile("scatha_\\d+");
    private static final Pattern WORM_PAT       = Pattern.compile("worm_\\d+");

    private static void parseInventoryData(JsonObject member, DungeonData result) {
        try {
            if (!member.has("inventory")) return;
            JsonObject inv = member.getAsJsonObject("inventory");

            List<CompoundTag> mainItems  = parseSlots(inv, "inv_contents");
            List<CompoundTag> echestItems = parseSlots(inv, "ender_chest_contents");
            List<CompoundTag> allItems = new ArrayList<>(mainItems.size() + echestItems.size());
            for (CompoundTag c : mainItems)   if (c != null) allItems.add(c);
            for (CompoundTag c : echestItems) if (c != null) allItems.add(c);

            for (CompoundTag item : allItems) {
                String id = getItemId(item);
                if (result.ragnarockChimera < 0 && "RAGNAROCK_AXE".equals(id))
                    result.ragnarockChimera = getEnchantLevel(item, "chimera");
                if (result.termUltimate == null && id != null && id.contains("TERMINATOR"))
                    result.termUltimate = getUltimateEnchant(item);
            }

            List<CompoundTag> armorSlots = parseSlots(inv, "inv_armor");
            if (!armorSlots.isEmpty()) {
                result.armorStars = new int[]{
                    getStarCount(armorSlots.size() > 3 ? armorSlots.get(3) : null),
                    getStarCount(armorSlots.size() > 2 ? armorSlots.get(2) : null),
                    getStarCount(armorSlots.size() > 1 ? armorSlots.get(1) : null),
                    getStarCount(armorSlots.size() > 0 ? armorSlots.get(0) : null)
                };
            }

            List<CompoundTag> equipSlots = parseSlots(inv, "equipment_contents");
            if (!equipSlots.isEmpty()) {
                result.equipStars = new int[]{
                    getStarCount(equipSlots.size() > 0 ? equipSlots.get(0) : null),
                    getStarCount(equipSlots.size() > 1 ? equipSlots.get(1) : null),
                    getStarCount(equipSlots.size() > 2 ? equipSlots.get(2) : null),
                    getStarCount(equipSlots.size() > 3 ? equipSlots.get(3) : null)
                };
            }
        } catch (Exception ignored) { fishmod.utils.debug.FishDiag.fail("HypixelApi.5", "parseInventoryData failed", ignored);}
    }

    private static List<CompoundTag> parseSlots(JsonObject inventory, String key) {
        try {
            if (!inventory.has(key)) return Collections.emptyList();
            JsonObject slot = inventory.getAsJsonObject(key);
            if (!slot.has("data")) return Collections.emptyList();
            return decodeItemData(slot.get("data").getAsString());
        } catch (Exception e) { fishmod.utils.debug.FishDiag.fail("HypixelApi.6", "parseSlots failed", e);
            return Collections.emptyList();
        }
    }

    private static List<CompoundTag> decodeItemData(String b64) {
        try {
            if (b64 == null || b64.isEmpty()) return Collections.emptyList();
            byte[] bytes = java.util.Base64.getDecoder().decode(b64);
            CompoundTag root = NbtIo.readCompressed(new ByteArrayInputStream(bytes), NbtAccounter.unlimitedHeap());
            ListTag items = root.getList("i").orElse(null);
            if (items == null) return Collections.emptyList();
            List<CompoundTag> out = new ArrayList<>(items.size());
            for (int i = 0; i < items.size(); i++) {
                CompoundTag c = items.getCompound(i).orElse(null);
                out.add(c != null && !c.isEmpty() ? c : null);
            }
            return out;
        } catch (Exception e) { fishmod.utils.debug.FishDiag.fail("HypixelApi.12", "decodeItemData failed", e);
            return Collections.emptyList();
        }
    }

    private static CompoundTag getTag(CompoundTag item) {
        if (item == null) return null;
        try {
            Tag el = item.get("tag");
            if (el == null) return null;
            return el.asCompound().orElse(null);
        } catch (Exception e) { fishmod.utils.debug.FishDiag.fail("HypixelApi.13", "getTag failed", e); return null; }
    }

    private static CompoundTag getExtras(CompoundTag item) {
        CompoundTag tag = getTag(item);
        if (tag == null) return null;
        try {
            Tag el = tag.get("ExtraAttributes");
            if (el == null) return null;
            return el.asCompound().orElse(null);
        } catch (Exception e) { fishmod.utils.debug.FishDiag.fail("HypixelApi.14", "getExtras failed", e); return null; }
    }

    private static String getItemId(CompoundTag item) {
        CompoundTag extras = getExtras(item);
        if (extras == null) return null;
        try {
            Tag el = extras.get("id");
            if (el == null) return null;
            return el.asString().orElse(null);
        } catch (Exception e) { fishmod.utils.debug.FishDiag.fail("HypixelApi.15", "getItemId failed", e); return null; }
    }

    private static boolean isSoulboundItem(CompoundTag item, CompoundTag ex) {
        try { if (ex != null && ex.contains("donated_museum")) return true; } catch (Exception ignored) { fishmod.utils.debug.FishDiag.fail("HypixelApi.16", "isSoulboundItem failed", ignored);}
        try {
            CompoundTag tag = getTag(item);
            CompoundTag disp = tag != null ? compound(tag, "display") : null;
            ListTag lore = disp != null ? disp.getList("Lore").orElse(null) : null;
            if (lore != null) for (int i = 0; i < lore.size(); i++) {
                String s = lore.getString(i).orElse("");
                if (s.contains("Co-op Soulbound") || s.contains("§8Soulbound")) return true;
            }
        } catch (Exception ignored) { fishmod.utils.debug.FishDiag.fail("HypixelApi.17", "isSoulboundItem failed", ignored);}
        return false;
    }

    private static int getEnchantLevel(CompoundTag item, String enchantName) {
        CompoundTag extras = getExtras(item);
        if (extras == null) return -1;
        try {
            Tag encEl = extras.get("enchantments");
            if (encEl == null) return -1;
            CompoundTag enchants = encEl.asCompound().orElse(null);
            if (enchants == null) return -1;
            return enchants.getIntOr(enchantName, -1);
        } catch (Exception e) { fishmod.utils.debug.FishDiag.fail("HypixelApi.18", "getEnchantLevel failed", e); return -1; }
    }

    private static String getUltimateEnchant(CompoundTag item) {
        CompoundTag extras = getExtras(item);
        if (extras == null) return null;
        try {
            Tag encEl = extras.get("enchantments");
            if (encEl != null) {
                CompoundTag enchants = encEl.asCompound().orElse(null);
                if (enchants != null) {
                    for (String k : enchants.keySet()) {
                        if (!k.startsWith("ultimate_")) continue;
                        int lvl = enchants.getIntOr(k, 0);
                        String name = k.substring("ultimate_".length()).replace("_", " ");
                        name = Character.toUpperCase(name.charAt(0)) + name.substring(1);
                        return name + " " + toRoman(lvl);
                    }
                }
            }
            CompoundTag tag = getTag(item);
            if (tag == null) return null;
            Tag displayEl = tag.get("display");
            if (displayEl == null) return null;
            CompoundTag display = displayEl.asCompound().orElse(null);
            if (display == null) return null;
            ListTag lore = display.getList("Lore").orElse(null);
            if (lore == null || lore.isEmpty()) return null;
            for (int i = 0; i < lore.size(); i++) {
                String line = STRIP_COLOR.matcher(lore.getString(i).orElse("")).replaceAll("").trim();
                Matcher m = ULTIMATE_PAT.matcher(line);
                if (m.find()) return m.group(1).trim() + " " + m.group(2);
            }
        } catch (Exception ignored) { fishmod.utils.debug.FishDiag.fail("HypixelApi.19", "getUltimateEnchant failed", ignored);}
        return null;
    }

    private static int getStarCount(CompoundTag item) {
        CompoundTag extras = getExtras(item);
        if (extras != null) {
            try {
                int lvl = extras.getIntOr("dungeon_item_level", -1);
                if (lvl >= 0) return Math.min(lvl, 5);
            } catch (Exception ignored) { fishmod.utils.debug.FishDiag.fail("HypixelApi.20", "getStarCount failed", ignored);}
        }
        try {
            CompoundTag tag = getTag(item);
            if (tag == null) return 0;
            Tag displayEl = tag.get("display");
            if (displayEl == null) return 0;
            CompoundTag display = displayEl.asCompound().orElse(null);
            if (display == null) return 0;
            Tag nameEl = display.get("Name");
            if (nameEl == null) return 0;
            String name = STRIP_COLOR.matcher(nameEl.asString().orElse("")).replaceAll("");
            return Math.min(5, (int) name.chars().filter(c -> c == '✪').count());
        } catch (Exception e) { fishmod.utils.debug.FishDiag.fail("HypixelApi.21", "getStarCount failed", e); return 0; }
    }

    private static int computeMagicalPower(JsonObject member) {
        try {
            if (member.has("accessory_bag_storage")) {
                JsonObject abs = member.getAsJsonObject("accessory_bag_storage");
                if (abs.has("highest_magical_power"))
                    return (int) abs.get("highest_magical_power").getAsDouble();
                if (abs.has("magical_power"))
                    return (int) abs.get("magical_power").getAsDouble();
            }
        } catch (Exception ignored) { fishmod.utils.debug.FishDiag.fail("HypixelApi.22", "computeMagicalPower failed", ignored);}

        try {
            if (!member.has("accessory_bag_storage")) return -1;
            JsonObject abs = member.getAsJsonObject("accessory_bag_storage");
            List<CompoundTag> items = parseSlots(abs, "bag_storage");
            if (items.isEmpty()) return -1;

            java.util.Set<String> seen = new java.util.HashSet<>();
            int total = 0;
            for (CompoundTag item : items) {
                if (item == null) continue;
                String id = getItemId(item);
                if (id != null && !seen.add(id)) continue;

                CompoundTag tag = getTag(item);
                if (tag == null) continue;
                Tag displayEl = tag.get("display");
                if (displayEl == null) continue;
                CompoundTag display = displayEl.asCompound().orElse(null);
                if (display == null) continue;
                ListTag lore = display.getList("Lore").orElse(null);
                if (lore == null || lore.isEmpty()) continue;

                for (int i = lore.size() - 1; i >= 0; i--) {
                    String line = STRIP_COLOR.matcher(lore.getString(i).orElse("")).replaceAll("").trim();
                    if (!line.isEmpty()) { total += mpForRarity(line); break; }
                }
            }
            return total;
        } catch (Exception e) { fishmod.utils.debug.FishDiag.fail("HypixelApi.23", "computeMagicalPower failed", e); return -1; }
    }

    private static int mpForRarity(String rarityLine) {
        if (rarityLine.startsWith("MYTHIC"))       return 22;
        if (rarityLine.startsWith("LEGENDARY"))    return 16;
        if (rarityLine.startsWith("EPIC"))         return 12;
        if (rarityLine.startsWith("RARE"))         return 8;
        if (rarityLine.startsWith("UNCOMMON"))     return 5;
        if (rarityLine.startsWith("VERY SPECIAL")) return 5;
        if (rarityLine.startsWith("COMMON"))       return 3;
        if (rarityLine.startsWith("SPECIAL"))      return 3;
        return 0;
    }

    private static String toRoman(int n) {
        if (n <= 0) return String.valueOf(n);
        String[] v = {"M","CM","D","CD","C","XC","L","XL","X","IX","V","IV","I"};
        int[]    r = {1000,900,500,400,100, 90, 50, 40, 10,  9,  5,  4,  1};
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < r.length; i++) while (n >= r[i]) { sb.append(v[i]); n -= r[i]; }
        return sb.toString();
    }

    public interface DungeonDataCallback {
        void onData(DungeonData data);
    }

    private static DungeonData failedData() { return failedData("error"); }

    private static DungeonData failedData(String reason) {
        DungeonData d = new DungeonData();
        d.failed = true;
        d.failReason = reason;
        return d;
    }

    public static boolean isServerError(DungeonData d) {
        return d != null && d.failed && d.failReason != null && d.failReason.startsWith("proxy HTTP 5");
    }

    public static void getByNameSilent(String ign, DungeonDataCallback rawCallback) { getByNameSilent(ign, rawCallback, true); }

    private static void getByNameSilent(String ign, DungeonDataCallback rawCallback, boolean retry) {
        DungeonDataCallback callback = d -> {
            if (retry && isServerError(d)) CompletableFuture.delayedExecutor(2, java.util.concurrent.TimeUnit.SECONDS).execute(() -> getByNameSilent(ign, rawCallback, false));
            else Minecraft.getInstance().execute(() -> rawCallback.onData(d));
        };
        String cachedUuid = getCachedUuid(ign);
        if (cachedUuid != null) { fetchProfilesSilent(cachedUuid, callback); return; }
        resolveUuid(ign, 0, uuid -> {
            if (uuid == null) { callback.onData(failedData(FAIL_NOT_FOUND)); return; }
            fetchProfilesSilent(uuid, callback);
        });
    }

    private static void fetchProfilesSilent(String uuidStr, DungeonDataCallback callback) {
        HttpRequest req;
        try {
            req = proxyGet("/skyblock/profiles?uuid=" + uuidStr, 10);
        } catch (Exception e) { fishmod.utils.debug.FishDiag.fail("HypixelApi.24", "fetchProfilesSilent failed", e); callback.onData(failedData()); return; }
        HTTP.sendAsync(req, HttpResponse.BodyHandlers.ofString())
            .thenAccept(resp -> {
                if (friendlyProxyError(resp) != null) { callback.onData(failedData("proxy HTTP " + resp.statusCode())); return; }
                try {
                    JsonObject root = JsonParser.parseString(resp.body()).getAsJsonObject();
                    if (!root.get("success").getAsBoolean()) { callback.onData(failedData("api success=false")); return; }
                    if (!root.has("profiles") || !root.get("profiles").isJsonArray()) { callback.onData(new DungeonData()); return; }
                    for (JsonElement profileEl : root.getAsJsonArray("profiles")) {
                        JsonObject profile = profileEl.getAsJsonObject();
                        if (!profile.has("selected") || !profile.get("selected").getAsBoolean()) continue;
                        JsonObject members = profile.getAsJsonObject("members");
                        if (members == null || !members.has(uuidStr)) continue;
                        JsonObject member = members.getAsJsonObject(uuidStr);
                        if (!member.has("dungeons")) continue;
                        callback.onData(parseDungeonData(uuidStr, member));
                        return;
                    }
                } catch (Exception e) { fishmod.utils.debug.FishDiag.fail("HypixelApi.25", "fetchProfilesSilent failed", e);
                    callback.onData(failedData());
                    return;
                }
                callback.onData(new DungeonData());
            })
            .exceptionally(e -> { fishmod.utils.debug.FishDiag.fail("HypixelApi.26", "fetchProfilesSilent request future failed", e); callback.onData(failedData()); return null; });
    }

    public static void fetchSelectedProfile(String uuidStr, java.util.function.Consumer<JsonObject> cb) {
        HttpRequest req;
        try {
            req = proxyGet("/skyblock/profiles?uuid=" + uuidStr, 10);
        } catch (Exception e) { fishmod.utils.debug.FishDiag.fail("HypixelApi.ach4", "fetchSelectedProfile build failed", e); cb.accept(null); return; }
        HTTP.sendAsync(req, HttpResponse.BodyHandlers.ofString())
            .thenAccept(resp -> {
                if (friendlyProxyError(resp) != null) { cb.accept(null); return; }
                try {
                    JsonObject root = JsonParser.parseString(resp.body()).getAsJsonObject();
                    if (!root.has("success") || !root.get("success").getAsBoolean() || !root.has("profiles") || !root.get("profiles").isJsonArray()) { cb.accept(null); return; }
                    for (JsonElement profileEl : root.getAsJsonArray("profiles")) {
                        JsonObject profile = profileEl.getAsJsonObject();
                        if (!profile.has("selected") || !profile.get("selected").getAsBoolean()) continue;
                        JsonObject members = profile.getAsJsonObject("members");
                        if (members == null || !members.has(uuidStr)) continue;
                        cb.accept(profile);
                        return;
                    }
                    cb.accept(null);
                } catch (Exception e) { fishmod.utils.debug.FishDiag.fail("HypixelApi.ach5", "fetchSelectedProfile parse failed", e); cb.accept(null); }
            })
            .exceptionally(e -> { fishmod.utils.debug.FishDiag.fail("HypixelApi.ach6", "fetchSelectedProfile request failed", e); cb.accept(null); return null; });
    }

    public static void fetchJson(String urlOrPath, java.util.function.Consumer<JsonObject> cb) {
        HttpRequest req;
        try {
            boolean proxy = urlOrPath.startsWith("/");
            HttpRequest.Builder b = HttpRequest.newBuilder().uri(URI.create(proxy ? PROXY_URL + urlOrPath : urlOrPath))
                .header("User-Agent", "Mozilla/5.0").timeout(Duration.ofSeconds(12)).GET();
            if (proxy) b.header("X-FishMod-Token", MOD_TOKEN).header("X-FishMod-Caller", callerId());
            req = b.build();
        } catch (Exception e) { fishmod.utils.debug.FishDiag.fail("HypixelApi.ach7", "fetchJson build failed", e); cb.accept(null); return; }
        HTTP.sendAsync(req, HttpResponse.BodyHandlers.ofString())
            .thenAccept(resp -> {
                try {
                    if (resp.statusCode() != 200) { cb.accept(null); return; }
                    cb.accept(JsonParser.parseString(resp.body()).getAsJsonObject());
                } catch (Exception e) { cb.accept(null); }
            })
            .exceptionally(e -> { cb.accept(null); return null; });
    }

    public static void getByName(Minecraft mc, String ign, DungeonDataCallback callback) {
        mc.schedule(() -> FishUtil.addChatMessage(Component.literal("§7Looking up " + ign + "...")));
        resolveUuid(ign, 0, uuid -> {
            if (uuid == null) {
                mc.schedule(() -> FishUtil.addChatMessage(Component.literal("§cPlayer not found: " + ign)));
                return;
            }
            fetchProfiles(mc, uuid, callback);
        });
    }

    private static void resolveUuid(String ign, int attempt, java.util.function.Consumer<String> cb) {
        if (attempt == 0) {
            String cached = getCachedUuid(ign);
            if (cached != null) { cb.accept(cached); return; }
        }
        String url; final int next;
        switch (attempt) {
            case 0 -> { url = "https://api.mojang.com/users/profiles/minecraft/" + ign; next = 1; }
            case 1 -> { url = "https://api.ashcon.app/mojang/v2/user/" + ign;           next = 2; }
            case 2 -> { url = "https://playerdb.co/api/player/minecraft/" + ign;        next = 3; }
            default -> { cb.accept(null); return; }
        }
        HttpRequest req;
        try {
            req = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .timeout(Duration.ofSeconds(8))
                    .header("User-Agent", "FishMod/1.0")
                    .GET()
                    .build();
        } catch (Exception e) { fishmod.utils.debug.FishDiag.fail("HypixelApi.27", "resolveUuid failed", e); resolveUuid(ign, next, cb); return; }

        HTTP.sendAsync(req, HttpResponse.BodyHandlers.ofString())
                .thenAccept(resp -> {
                    int code = resp.statusCode();
                    String uuid = (code >= 200 && code < 300) ? parseUuid(resp.body()) : null;
                    if (uuid != null) { putUuid(ign, uuid); acceptOnce(cb, uuid); return; }
                    boolean transientErr = code == 429 || code == 408 || code >= 500;
                    if (attempt == 0 && !transientErr) { acceptOnce(cb, null); return; }
                    resolveUuid(ign, next, cb);
                })
                .exceptionally(e -> { fishmod.utils.debug.FishDiag.fail("HypixelApi.28", "resolveUuid request future failed", e); resolveUuid(ign, next, cb); return null; });
    }

    private static void acceptOnce(java.util.function.Consumer<String> cb, String uuid) {
        try { cb.accept(uuid); }
        catch (Throwable t) { fishmod.utils.debug.FishDiag.fail("HypixelApi.28b", "resolveUuid callback threw", t); }
    }

    public static void resolveUuidAsync(String ign, java.util.function.Consumer<String> cb) {
        resolveUuid(ign, 0, cb);
    }

    private static String parseUuid(String body) {
        try {
            JsonObject obj = JsonParser.parseString(body).getAsJsonObject();
            String uuid = null;
            if (obj.has("id"))        uuid = obj.get("id").getAsString();
            else if (obj.has("uuid")) uuid = obj.get("uuid").getAsString();
            else if (obj.has("data")) {
                JsonObject player = obj.getAsJsonObject("data").getAsJsonObject("player");
                if (player.has("id")) uuid = player.get("id").getAsString();
            }
            return (uuid != null && !uuid.isEmpty()) ? uuid.replace("-", "") : null;
        } catch (Exception e) { fishmod.utils.debug.FishDiag.fail("HypixelApi.29", "parseUuid failed", e); return null; }
    }

    private static DungeonData parseDungeonData(String uuidStr, JsonObject member) {
        DungeonData result = new DungeonData();
        if (!member.has("dungeons")) return result;
        JsonObject dungeons = member.getAsJsonObject("dungeons");
        if (dungeons.has("selected_dungeon_class") && !dungeons.get("selected_dungeon_class").isJsonNull())
            result.selectedClass = dungeons.get("selected_dungeon_class").getAsString();

        if (dungeons.has("dungeon_types")) {
            JsonObject types = dungeons.getAsJsonObject("dungeon_types");
            if (types.has("catacombs")) {
                JsonObject cata = types.getAsJsonObject("catacombs");
                if (cata.has("experience"))
                    result.cataXp = cata.get("experience").getAsLong();
                for (int f = 0; f <= 7; f++)
                    result.cataPbs[f] = extractFloorPb(cata, f);
            }

            long totalRuns = 0;
            if (types.has("catacombs")) {
                JsonObject dt = types.getAsJsonObject("catacombs");
                String countField = dt.has("tier_completions") ? "tier_completions" : "times_played";
                if (dt.has(countField)) {
                    for (Map.Entry<String, JsonElement> e : dt.getAsJsonObject(countField).entrySet()) {
                        int f = parseFloorKey(e.getKey());
                        if (f < 0) continue;
                        long v = e.getValue().getAsLong();
                        if (f <= 7) result.cataTimes[f] = v;
                        totalRuns += v;
                    }
                }
            }
            if (types.has("master_catacombs")) {
                JsonObject dt = types.getAsJsonObject("master_catacombs");
                String countField = dt.has("tier_completions") ? "tier_completions" : "times_played";
                if (dt.has(countField)) {
                    for (Map.Entry<String, JsonElement> e : dt.getAsJsonObject(countField).entrySet()) {
                        int f = parseFloorKey(e.getKey());
                        if (f < 0) continue;
                        long v = e.getValue().getAsLong();
                        if (f >= 1 && f <= 7) result.masterTimes[f] = v;
                        totalRuns += v;
                    }
                }
            }
            long totalSecrets = dungeons.has("secrets") ? dungeons.get("secrets").getAsLong() : 0;
            result.totalSecrets = totalSecrets;
            result.totalRuns    = totalRuns;
            if (totalRuns > 0) {
                result.secretAverage = String.format("%.1f", (double) totalSecrets / totalRuns);
            }
            result.cataLevel = calcCataLevel(result.cataXp);

            if (types.has("master_catacombs")) {
                JsonObject mc = types.getAsJsonObject("master_catacombs");
                for (int f = 1; f <= 7; f++)
                    result.masterPbs[f] = extractFloorPb(mc, f);
            }
        }

        if (dungeons.has("player_classes")) {
            JsonObject classes = dungeons.getAsJsonObject("player_classes");
            for (String cls : new String[]{"healer", "mage", "berserk", "archer", "tank"}) {
                if (classes.has(cls)) {
                    JsonObject c = classes.getAsJsonObject(cls);
                    if (c.has("experience"))
                        result.classXp.put(cls, c.get("experience").getAsLong());
                }
            }
        }

        parseInventoryData(member, result);

        result.magicalPower = computeMagicalPower(member);
        result.skillAverage = computeSkillAverage(member);

        return result;
    }

    public static String computeSkillAverage(JsonObject member) {
        try {
            JsonObject nested = null;
            if (member.has("player_data") && member.get("player_data").isJsonObject()) {
                JsonObject playerData = member.getAsJsonObject("player_data");
                if (playerData.has("experience") && playerData.get("experience").isJsonObject())
                    nested = playerData.getAsJsonObject("experience");
            }

            boolean any = false;
            double total = 0;
            for (String skill : AVG_SKILLS) {
                Double xp = null;
                if (nested != null) {
                    String nestedKey = "SKILL_" + skill.toUpperCase(java.util.Locale.ROOT);
                    if (nested.has(nestedKey) && !nested.get(nestedKey).isJsonNull())
                        xp = nested.get(nestedKey).getAsDouble();
                }
                if (xp == null) {
                    String flatKey = "experience_skill_" + skill;
                    if (member.has(flatKey) && !member.get(flatKey).isJsonNull())
                        xp = member.get(flatKey).getAsDouble();
                }
                if (xp == null) continue;
                any = true;
                total += skillLevelFor((long) (double) xp, SKILL_CAPS.get(skill));
            }
            if (!any) return null;
            return String.format("%.1f", total / AVG_SKILLS.length);
        } catch (Exception e) { fishmod.utils.debug.FishDiag.fail("HypixelApi.30", "computeSkillAverage failed", e); return null; }
    }

    public static int calcCataLevel(long xp) {
        for (int i = CATA_XP_TABLE.length - 1; i >= 0; i--) {
            if (xp >= CATA_XP_TABLE[i]) {
                if (i == CATA_XP_TABLE.length - 1)
                    return (int)(i + (xp - CATA_XP_TABLE[i]) / CATA_OVERFLOW_XP_PER_LEVEL);
                return i;
            }
        }
        return 0;
    }

    private static String extractFloorPb(JsonObject dungeonType, int floor) {
        String floorKey = String.valueOf(floor);
        for (String[] pair : new String[][]{{"fastest_time_s_plus", "S+"}, {"fastest_time_s", "S"}}) {
            if (dungeonType.has(pair[0])) {
                JsonObject times = dungeonType.getAsJsonObject(pair[0]);
                if (times.has(floorKey)) {
                    long ms = times.get(floorKey).getAsLong();
                    long s = ms / 1000;
                    return String.format("%d:%02d %s", s / 60, s % 60, pair[1]);
                }
            }
        }
        return null;
    }

    public static int parseFloorKey(String key) {
        try {
            if (DIGITS_PAT.matcher(key).matches())       return Integer.parseInt(key);
            if (key.startsWith("floor_"))   return Integer.parseInt(key.substring(6));
        } catch (NumberFormatException ignored) { fishmod.utils.debug.FishDiag.fail("HypixelApi.31", "parseFloorKey failed", ignored);}
        return -1;
    }

    private static void fetchProfiles(Minecraft mc, String uuidStr, DungeonDataCallback callback) {
        HttpRequest req;
        try {
            req = proxyGet("/skyblock/profiles?uuid=" + uuidStr, 10);
        } catch (Exception e) { fishmod.utils.debug.FishDiag.fail("HypixelApi.32", "fetchProfiles failed", e); return; }

        HTTP.sendAsync(req, HttpResponse.BodyHandlers.ofString())
            .thenAccept(resp -> {
                String friendly = friendlyProxyError(resp);
                if (friendly != null) {
                    mc.schedule(() -> FishUtil.addChatMessage(Component.literal(friendly)));
                    return;
                }
                try {
                    JsonObject root = JsonParser.parseString(resp.body()).getAsJsonObject();
                    if (!root.get("success").getAsBoolean()) {
                        mc.schedule(() -> FishUtil.addChatMessage(Component.literal("§cAPI error — proxy rejected request.")));
                        return;
                    }
                    JsonArray profiles = root.has("profiles") && root.get("profiles").isJsonArray() ? root.getAsJsonArray("profiles") : new JsonArray();
                    for (JsonElement profileEl : profiles) {
                        JsonObject profile = profileEl.getAsJsonObject();
                        if (!profile.has("selected") || !profile.get("selected").getAsBoolean()) continue;
                        JsonObject members = profile.getAsJsonObject("members");
                        if (members == null || !members.has(uuidStr)) continue;
                        JsonObject member = members.getAsJsonObject(uuidStr);
                        if (!member.has("dungeons")) continue;
                        callback.onData(parseDungeonData(uuidStr, member));
                        return;
                    }
                    mc.schedule(() -> FishUtil.addChatMessage(Component.literal("§cNo active Skyblock profile found.")));
                } catch (Exception e) { fishmod.utils.debug.FishDiag.fail("HypixelApi.33", "fetchProfiles failed", e);
                    mc.schedule(() -> FishUtil.addChatMessage(Component.literal("§cAPI parse error: " + e.getMessage())));
                }
            })
            .exceptionally(e -> { fishmod.utils.debug.FishDiag.fail("HypixelApi.34", "fetchProfiles request future failed", e); mc.schedule(() -> FishUtil.addChatMessage(Component.literal("§cAPI request failed."))); return null; });
    }

    private static String friendlyProxyError(HttpResponse<String> resp) {
        int code = resp.statusCode();
        String body = resp.body();
        String trimmed = body == null ? "" : body.trim();
        boolean looksJson = trimmed.startsWith("{") || trimmed.startsWith("[");
        if (code >= 200 && code < 300 && looksJson) return null;
        if (code == 403 && trimmed.contains("\"blocked\""))
            return "§cFishMod API access is blocked for you by an admin.";
        if (code == 429 || trimmed.contains("error code: 1015") || trimmed.contains("error code: 1027"))
            return "§cHypixel proxy is rate-limited (429) — try again in a bit.";
        if (code == 502 || code == 503 || code == 504)
            return "§cHypixel proxy unreachable (" + code + ") — try again shortly.";
        if (code >= 400) return "§cHypixel proxy error (HTTP " + code + ").";
        if (!looksJson) return "§cHypixel proxy returned a non-JSON response (HTTP " + code + ").";
        return null;
    }

    public static void dumpMemberKeys(Minecraft mc, String ign) {
        mc.schedule(() -> FishUtil.addChatMessage(Component.literal("§7Looking up " + ign + " (raw)...")));
        HttpRequest uuidReq;
        try {
            uuidReq = HttpRequest.newBuilder()
                .uri(URI.create("https://api.mojang.com/users/profiles/minecraft/" + ign))
                .timeout(Duration.ofSeconds(10)).GET().build();
        } catch (Exception e) { fishmod.utils.debug.FishDiag.fail("HypixelApi.35", "dumpMemberKeys failed", e); return; }
        HTTP.sendAsync(uuidReq, HttpResponse.BodyHandlers.ofString()).thenAccept(ur -> {
            try {
                String uuid = JsonParser.parseString(ur.body()).getAsJsonObject().get("id").getAsString();
                HttpRequest req = proxyGet("/skyblock/profiles?uuid=" + uuid, 10);
                HTTP.sendAsync(req, HttpResponse.BodyHandlers.ofString()).thenAccept(r -> {
                    try {
                        JsonObject root = JsonParser.parseString(r.body()).getAsJsonObject();
                        for (JsonElement profileEl : root.getAsJsonArray("profiles")) {
                            JsonObject profile = profileEl.getAsJsonObject();
                            if (!profile.has("selected") || !profile.get("selected").getAsBoolean()) continue;
                            JsonObject members = profile.getAsJsonObject("members");
                            JsonObject member = members == null ? null : members.getAsJsonObject(uuid);
                            if (member == null) { mc.schedule(() -> FishUtil.addChatMessage(Component.literal("§cmember not found"))); return; }
                            mc.schedule(() -> {
                                FishUtil.addChatMessage(Component.literal("§b--- accessory_bag_storage keys ---"));
                                if (member.has("accessory_bag_storage")) {
                                    JsonObject abs = member.getAsJsonObject("accessory_bag_storage");
                                    for (String key : abs.keySet())
                                        FishUtil.addChatMessage(Component.literal("§7" + key + " = " + abs.get(key).toString().substring(0, Math.min(60, abs.get(key).toString().length()))));
                                } else {
                                    FishUtil.addChatMessage(Component.literal("§cmissing"));
                                }
                                FishUtil.addChatMessage(Component.literal("§b--- End ---"));
                            });
                            return;
                        }
                    } catch (Exception e) { fishmod.utils.debug.FishDiag.fail("HypixelApi.36", "dumpMemberKeys failed", e);
                        mc.schedule(() -> FishUtil.addChatMessage(Component.literal("§cParse error: " + e.getMessage())));
                    }
                }).exceptionally(e -> { fishmod.utils.debug.FishDiag.fail("HypixelApi.37a", "dumpMemberKeys profile request failed", e);
                    mc.schedule(() -> FishUtil.addChatMessage(Component.literal("§cRequest failed: " + e.getMessage()))); return null; });
            } catch (Exception e) { fishmod.utils.debug.FishDiag.fail("HypixelApi.37", "dumpMemberKeys failed", e);
                mc.schedule(() -> FishUtil.addChatMessage(Component.literal("§cUUID error: " + e.getMessage())));
            }
        }).exceptionally(e -> { fishmod.utils.debug.FishDiag.fail("HypixelApi.37b", "dumpMemberKeys uuid request failed", e);
            mc.schedule(() -> FishUtil.addChatMessage(Component.literal("§cRequest failed: " + e.getMessage()))); return null; });
    }

    public static void dumpSkillKeys(Minecraft mc, String ign) {
        mc.schedule(() -> FishUtil.addChatMessage(Component.literal("§7Looking up " + ign + " (skills, raw)...")));
        HttpRequest uuidReq;
        try {
            uuidReq = HttpRequest.newBuilder()
                .uri(URI.create("https://api.mojang.com/users/profiles/minecraft/" + ign))
                .timeout(Duration.ofSeconds(10)).GET().build();
        } catch (Exception e) { fishmod.utils.debug.FishDiag.fail("HypixelApi.38", "dumpSkillKeys failed", e); return; }
        HTTP.sendAsync(uuidReq, HttpResponse.BodyHandlers.ofString()).thenAccept(ur -> {
            try {
                String uuid = JsonParser.parseString(ur.body()).getAsJsonObject().get("id").getAsString();
                HttpRequest req = proxyGet("/skyblock/profiles?uuid=" + uuid, 10);
                HTTP.sendAsync(req, HttpResponse.BodyHandlers.ofString()).thenAccept(r -> {
                    try {
                        JsonObject root = JsonParser.parseString(r.body()).getAsJsonObject();
                        for (JsonElement profileEl : root.getAsJsonArray("profiles")) {
                            JsonObject profile = profileEl.getAsJsonObject();
                            if (!profile.has("selected") || !profile.get("selected").getAsBoolean()) continue;
                            JsonObject member = profile.getAsJsonObject("members").getAsJsonObject(uuid);
                            mc.schedule(() -> {
                                FishUtil.addChatMessage(Component.literal("§b--- top-level skill/experience keys ---"));
                                boolean any = false;
                                for (String key : member.keySet()) {
                                    String lower = key.toLowerCase(java.util.Locale.ROOT);
                                    if (lower.contains("skill") || lower.contains("experience")) {
                                        any = true;
                                        String val = member.get(key).toString();
                                        FishUtil.addChatMessage(Component.literal("§7" + key + " = " + val.substring(0, Math.min(80, val.length()))));
                                    }
                                }
                                if (!any) FishUtil.addChatMessage(Component.literal("§cnone found"));
                                FishUtil.addChatMessage(Component.literal("§b--- player_data.experience ---"));
                                if (member.has("player_data") && member.get("player_data").isJsonObject()) {
                                    JsonObject pd = member.getAsJsonObject("player_data");
                                    if (pd.has("experience") && pd.get("experience").isJsonObject()) {
                                        JsonObject exp = pd.getAsJsonObject("experience");
                                        for (String key : exp.keySet())
                                            FishUtil.addChatMessage(Component.literal("§7" + key + " = " + exp.get(key).toString()));
                                    } else {
                                        FishUtil.addChatMessage(Component.literal("§cno experience object"));
                                    }
                                } else {
                                    FishUtil.addChatMessage(Component.literal("§cno player_data"));
                                }
                                FishUtil.addChatMessage(Component.literal("§b--- End ---"));
                            });
                            return;
                        }
                    } catch (Exception e) { fishmod.utils.debug.FishDiag.fail("HypixelApi.39", "dumpSkillKeys failed", e);
                        mc.schedule(() -> FishUtil.addChatMessage(Component.literal("§cParse error: " + e.getMessage())));
                    }
                });
            } catch (Exception e) { fishmod.utils.debug.FishDiag.fail("HypixelApi.40", "dumpSkillKeys failed", e);
                mc.schedule(() -> FishUtil.addChatMessage(Component.literal("§cUUID error: " + e.getMessage())));
            }
        });
    }

    public interface NetworthCallback { void onData(double networth, String profileName); }

    public static final double NETWORTH_BLOCKED = -2.0;

    public static void getNetworth(Minecraft mc, String ign, NetworthCallback cb) {
        NetworthCallback marshaled = (networth, profileName) -> mc.execute(() -> cb.onData(networth, profileName));
        String key = ign.toLowerCase(java.util.Locale.ROOT);
        synchronized (networthInFlight) {
            java.util.List<NetworthCallback> waiters = networthInFlight.get(key);
            if (waiters != null) {
                waiters.add(marshaled);
                return;
            }
            networthInFlight.put(key, new java.util.concurrent.CopyOnWriteArrayList<>(java.util.List.of(marshaled)));
        }
        java.util.concurrent.CompletableFuture.runAsync(() -> {
            NetworthCallback broadcast = (networth, profileName) -> {
                java.util.List<NetworthCallback> waiters;
                synchronized (networthInFlight) { waiters = networthInFlight.remove(key); }
                if (waiters != null) for (NetworthCallback w : waiters) w.onData(networth, profileName);
            };
            try {
                String uuid = resolveUuidBlocking(ign);
                if (uuid == null) { broadcast.onData(-1, null); return; }
                getNetworthLocal(uuid, broadcast);
            } catch (Throwable t) {
                fishmod.utils.debug.FishDiag.fail("HypixelApi.40b", "networth lookup threw for " + ign, t);
                broadcast.onData(-1, null);
            }
        }, NETWORTH_EXECUTOR);
    }

    private static void getNetworthLocal(String uuid, NetworthCallback cb) {
            try {
                HttpRequest req = proxyGet("/skyblock/profiles?uuid=" + uuid, 12);
                HttpResponse<String> r = HTTP.send(req, HttpResponse.BodyHandlers.ofString());
                JsonObject root = JsonParser.parseString(r.body()).getAsJsonObject();
                if (!root.has("success") || !root.get("success").getAsBoolean() || !root.has("profiles")) {
                    boolean blocked = r.statusCode() == 403
                        || (root.has("cause") && "blocked".equals(root.get("cause").getAsString()));
                    cb.onData(blocked ? NETWORTH_BLOCKED : -1, null); return;
                }
                JsonObject chosen = findSelectedProfile(root);
                if (chosen == null) { cb.onData(-1, null); return; }
                String pname = chosen.has("cute_name") ? chosen.get("cute_name").getAsString() : null;
                JsonObject member = chosen.getAsJsonObject("members").getAsJsonObject(uuid);
                if (member == null) {
                    fishmod.utils.debug.FishDebug.LOGGER.debug("[Networth] profile {} has no member entry for {}", pname, uuid);
                    cb.onData(-1, null); return;
                }

                JsonObject museumMember = null;
                if (chosen.has("profile_id")) {
                    try {
                        HttpResponse<String> mr = HTTP.send(proxyGet("/skyblock/museum?profile=" + chosen.get("profile_id").getAsString(), 12), HttpResponse.BodyHandlers.ofString());
                        JsonObject mroot = JsonParser.parseString(mr.body()).getAsJsonObject();
                        if (mroot.has("members") && mroot.getAsJsonObject("members").has(uuid))
                            museumMember = mroot.getAsJsonObject("members").getAsJsonObject(uuid);
                    } catch (Exception me) { fishmod.utils.debug.FishDiag.fail("HypixelApi.92", "museumValueNw failed", me); }
                }
                if (!fishmod.pv.price.ItemPricer.isReady()) fishmod.pv.price.ItemPricer.awaitReady(10_000L);
                if (!fishmod.pv.price.ItemPricer.isReady()) { cb.onData(-1, null); return; }
                fishmod.pv.networth.NetworthBreakdown nwb = fishmod.pv.networth.NetworthCalculator.calculate(member, chosen, museumMember);
                double total = nwb.total();
                if (!(total > 0)) { fishmod.utils.debug.FishDebug.LOGGER.debug("[Networth] {} total={} note={}", pname, total, nwb.note()); cb.onData(-1, null); return; }
                fishmod.utils.debug.FishDebug.LOGGER.debug("[Networth] {} total={}", pname, total);

                cb.onData(total, pname);
            } catch (Exception ex) { fishmod.utils.debug.FishDiag.fail("HypixelApi.42", "getNetworthLocal failed", ex);
                fishmod.utils.debug.FishDebug.LOGGER.warn("[Networth] error: {}", ex.toString());
                cb.onData(-1, null);
            }
    }

    private static CompoundTag compound(CompoundTag parent, String key) {
        try {
            Tag el = parent.get(key);
            if (el == null) return null;
            return el.asCompound().orElse(null);
        } catch (Exception e) { fishmod.utils.debug.FishDiag.fail("HypixelApi.82", "compound failed", e); return null; }
    }

    private static fishmod.features.hud.OverflowPetLevels.Rarity petRarity(String tier) {
        if ("SPECIAL".equals(tier) || "VERY_SPECIAL".equals(tier) || "DIVINE".equals(tier)) return fishmod.features.hud.OverflowPetLevels.Rarity.MYTHIC;
        try { return fishmod.features.hud.OverflowPetLevels.Rarity.valueOf(tier); }
        catch (Exception e) { fishmod.utils.debug.FishDiag.fail("HypixelApi.93", "petRarity failed", e); return fishmod.features.hud.OverflowPetLevels.Rarity.LEGENDARY; }
    }

    private static String resolveUuidBlocking(String ign) {
        String cached = getCachedUuid(ign);
        if (cached != null) return cached;
        try {
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create("https://api.mojang.com/users/profiles/minecraft/" + ign))
                    .timeout(Duration.ofSeconds(8)).header("User-Agent", "FishMod").GET().build();
            HttpResponse<String> r = HTTP.send(req, HttpResponse.BodyHandlers.ofString());
            int code = r.statusCode();
            if (code >= 200 && code < 300) {
                String uuid = parseUuid(r.body());
                if (uuid != null) { putUuid(ign, uuid); return uuid; }
            }
            boolean transientErr = code == 429 || code == 408 || code >= 500;
            if (!transientErr) return null;
        } catch (Exception ignored) { fishmod.utils.debug.FishDiag.fail("HypixelApi.94", "resolveUuidBlocking failed", ignored);}
        try {
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create("https://api.ashcon.app/mojang/v2/user/" + ign))
                    .timeout(Duration.ofSeconds(8)).header("User-Agent", "FishMod").GET().build();
            HttpResponse<String> r = HTTP.send(req, HttpResponse.BodyHandlers.ofString());
            if (r.statusCode() == 200) {
                String uuid = parseUuid(r.body());
                if (uuid != null) { putUuid(ign, uuid); return uuid; }
            }
        } catch (Exception ignored) { fishmod.utils.debug.FishDiag.fail("HypixelApi.95", "resolveUuidBlocking failed", ignored);}
        return null;
    }

    public interface EconomyCallback { void onData(double bank, double purse, String corpses); }

    public static final class PowderData {
        public long mithril  = -1;
        public long gemstone = -1;
        public long glacite  = -1;

        public boolean hasData() {
            return mithril >= 0 || gemstone >= 0 || glacite >= 0;
        }
    }

    public interface PowderCallback { void onData(PowderData data); }

    public static void getPowderByName(Minecraft mc, String ign, PowderCallback cb) {
        mc.schedule(() -> FishUtil.addChatMessage(Component.literal("§7Looking up " + ign + "'s powder...")));
        resolveUuid(ign, 0, uuid -> {
            if (uuid == null) {
                mc.schedule(() -> FishUtil.addChatMessage(Component.literal("§cPlayer not found: " + ign)));
                mc.execute(() -> cb.onData(new PowderData()));
                return;
            }
            fetchPowder(mc, uuid, cb);
        });
    }

    private static void fetchPowder(Minecraft mc, String uuidStr, PowderCallback cb) {
        HttpRequest req;
        try {
            req = proxyGet("/skyblock/profiles?uuid=" + uuidStr, 10);
        } catch (Exception e) { fishmod.utils.debug.FishDiag.fail("HypixelApi.96", "fetchPowder failed", e);
            mc.execute(() -> cb.onData(new PowderData()));
            return;
        }
        HTTP.sendAsync(req, HttpResponse.BodyHandlers.ofString())
            .thenAccept(resp -> {
                PowderData result = new PowderData();
                try {
                    JsonObject root = JsonParser.parseString(resp.body()).getAsJsonObject();
                    if (!root.get("success").getAsBoolean()) {
                        String msg = (root.has("cause") && "blocked".equals(root.get("cause").getAsString()))
                            ? "§cFishMod API access is blocked for you by an admin."
                            : "§cAPI error — proxy rejected request.";
                        mc.schedule(() -> FishUtil.addChatMessage(Component.literal(msg)));
                        mc.execute(() -> cb.onData(new PowderData()));
                        return;
                    }
                    JsonObject member = findSelectedMember(root, uuidStr);
                    if (member != null) result = parsePowder(member);
                } catch (Exception e) { fishmod.utils.debug.FishDiag.fail("HypixelApi.97", "fetchPowder failed", e);
                    mc.schedule(() -> FishUtil.addChatMessage(Component.literal("§cAPI parse error: " + e.getMessage())));
                }
                PowderData finalResult = result;
                mc.execute(() -> cb.onData(finalResult));
            })
            .exceptionally(e -> { fishmod.utils.debug.FishDiag.fail("HypixelApi.98", "fetchPowder request future failed", e);
                mc.schedule(() -> FishUtil.addChatMessage(Component.literal("§cAPI request failed.")));
                mc.execute(() -> cb.onData(new PowderData()));
                return null;
            });
    }

    private static JsonObject findSelectedProfile(JsonObject root) {
        if (!root.has("profiles") || root.get("profiles").isJsonNull()) return null;
        JsonObject chosen = null;
        for (JsonElement pe : root.getAsJsonArray("profiles")) {
            JsonObject p = pe.getAsJsonObject();
            if (p.has("selected") && p.get("selected").isJsonPrimitive() && p.get("selected").getAsBoolean()) { chosen = p; break; }
            if (chosen == null) chosen = p;
        }
        return chosen;
    }

    private static JsonObject findSelectedMember(JsonObject root, String uuidStr) {
        JsonObject chosen = findSelectedProfile(root);
        if (chosen == null || !chosen.has("members") || !chosen.get("members").isJsonObject()) return null;
        JsonObject members = chosen.getAsJsonObject("members");
        return members.has(uuidStr) ? members.getAsJsonObject(uuidStr) : null;
    }

    private static PowderData parsePowder(JsonObject member) {
        PowderData d = new PowderData();
        if (!member.has("mining_core")) return d;
        JsonObject core = member.getAsJsonObject("mining_core");
        d.mithril  = totalPowder(core, "mithril");
        d.gemstone = totalPowder(core, "gemstone");
        d.glacite  = totalPowder(core, "glacite");
        return d;
    }

    private static long totalPowder(JsonObject core, String type) {
        long current = readPowderField(core, "powder_" + type);
        long spent   = readPowderSpent(core, type);
        if (current < 0 && spent < 0) return -1;
        return Math.max(0, current) + Math.max(0, spent);
    }

    private static long readPowderSpent(JsonObject core, String type) {
        if (core.has("powder_spent") && !core.get("powder_spent").isJsonNull()) {
            JsonElement spentEl = core.get("powder_spent");
            if (spentEl.isJsonObject()) {
                long v = readPowderField(spentEl.getAsJsonObject(), type);
                if (v >= 0) return v;
            }
        }
        return readPowderField(core, "powder_spent_" + type);
    }

    private static long readPowderField(JsonObject obj, String key) {
        if (!obj.has(key) || obj.get(key).isJsonNull()) return -1;
        return (long) obj.get(key).getAsDouble();
    }

    public interface SeenCallback {
        void onData(String latestVersion, String latestDisplayVersion, Map<String, String> updateLinks, String welcomeText, String discordUrl, long nickClearedAt);
    }

    public static void reportSeen(String uuidNoDashes, String name, String modVersion, SeenCallback cb) {
        try {
            JsonObject o = new JsonObject();
            o.addProperty("uuid", uuidNoDashes);
            o.addProperty("name", name == null ? "" : name);
            o.addProperty("modVersion", modVersion == null ? "" : modVersion);
            if (fishmod.utils.config.values.FishSettings.boardReports) {
                try {
                    JsonObject f = new JsonObject();
                    for (java.lang.reflect.Field fd : fishmod.utils.config.values.FishSettings.class.getDeclaredFields()) {
                        if (fd.getType() == boolean.class && java.lang.reflect.Modifier.isStatic(fd.getModifiers())) f.addProperty(fd.getName(), fd.getBoolean(null) ? 1 : 0);
                    }
                    o.add("features", f);
                } catch (Throwable ignored) {}
            }
            HttpRequest req = proxy("/seen", 10)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(o.toString()))
                .build();
            HTTP.sendAsync(req, HttpResponse.BodyHandlers.ofString()).thenAccept(r -> {
                try {
                    JsonObject root = JsonParser.parseString(r.body()).getAsJsonObject();
                    if (!root.has("success") || !root.get("success").getAsBoolean()) { cb.onData(null, null, null, null, null, 0L); return; }
                    String latest = root.has("latestVersion") ? root.get("latestVersion").getAsString() : null;
                    String latestDisplay = root.has("latestDisplayVersion") ? root.get("latestDisplayVersion").getAsString() : null;
                    Map<String, String> links = root.has("updateLinks") && root.get("updateLinks").isJsonObject()
                        ? parseStringMap(root, "updateLinks") : null;
                    String welcome = root.has("welcomeText") ? root.get("welcomeText").getAsString() : null;
                    String discord = root.has("discordUrl") ? root.get("discordUrl").getAsString() : null;
                    long nickClearedAt = root.has("nickClearedAt") ? root.get("nickClearedAt").getAsLong() : 0L;
                    cb.onData(latest, latestDisplay, links, welcome, discord, nickClearedAt);
                } catch (Exception ignored) { fishmod.utils.debug.FishDiag.fail("HypixelApi.99", "reportSeen failed", ignored); cb.onData(null, null, null, null, null, 0L); }
            }).exceptionally(t -> { fishmod.utils.debug.FishDiag.fail("HypixelApi.100", "reportSeen request future failed", t); cb.onData(null, null, null, null, null, 0L); return null; });
        } catch (Exception e) { fishmod.utils.debug.FishDiag.fail("HypixelApi.101", "reportSeen failed", e); cb.onData(null, null, null, null, null, 0L); }
    }

    public static void uploadNick(String uuidNoDashes, String nick) {
        try {
            JsonObject o = new JsonObject();
            o.addProperty("uuid", uuidNoDashes);
            o.addProperty("nick", nick == null ? "" : nick);
            HttpRequest req = proxy("/nick", 10)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(o.toString()))
                .build();
            HTTP.sendAsync(req, HttpResponse.BodyHandlers.ofString());
        } catch (Exception ignored) { fishmod.utils.debug.FishDiag.fail("HypixelApi.102", "uploadNick failed", ignored);}
    }

    public static void fetchNicks(java.util.Collection<String> uuidsNoDashes,
                                  java.util.function.Consumer<Map<String, String>> cb) {
        fetchNicks(uuidsNoDashes, cb, true);
    }

    private static void fetchNicks(java.util.Collection<String> uuidsNoDashes,
                                   java.util.function.Consumer<Map<String, String>> cb, boolean mayRetry) {
        if (uuidsNoDashes == null || uuidsNoDashes.isEmpty()) { cb.accept(java.util.Map.of()); return; }
        try {
            String q = String.join(",", uuidsNoDashes);
            HttpRequest req = proxyGet("/nicks?uuids=" + q, 10);
            HTTP.sendAsync(req, HttpResponse.BodyHandlers.ofString()).thenAccept(r -> {
                String body = r.body();
                if (r.statusCode() != 200 || body == null || !body.stripLeading().startsWith("{")) {
                    if (mayRetry) {
                        CompletableFuture.delayedExecutor(5, java.util.concurrent.TimeUnit.SECONDS)
                            .execute(() -> fetchNicks(uuidsNoDashes, cb, false));
                    } else {
                        fishmod.utils.debug.FishDebug.LOGGER.debug("[Nicks] bad response: http={}", r.statusCode());
                        cb.accept(java.util.Map.of());
                    }
                    return;
                }
                Map<String, String> out = new HashMap<>();
                try {
                    JsonObject root = JsonParser.parseString(body).getAsJsonObject();
                    if (root.has("nicks") && root.get("nicks").isJsonObject())
                        for (var e : root.getAsJsonObject("nicks").entrySet())
                            if (e.getValue() != null && !e.getValue().isJsonNull())
                                out.put(e.getKey(), e.getValue().getAsString());
                } catch (Exception ignored) { fishmod.utils.debug.FishDiag.fail("HypixelApi.103", "fetchNicks failed", ignored);}
                cb.accept(out);
            }).exceptionally(t -> { fishmod.utils.debug.FishDiag.fail("HypixelApi.104", "fetchNicks request future failed", t); cb.accept(java.util.Map.of()); return null; });
        } catch (Exception e) { fishmod.utils.debug.FishDiag.fail("HypixelApi.105", "fetchNicks failed", e); cb.accept(java.util.Map.of()); }
    }

    public static void uploadItems(String uuidNoDashes, String itemsJson, Runnable onRetry) {
        try {
            JsonObject o = new JsonObject();
            o.addProperty("uuid", uuidNoDashes);
            o.addProperty("items", itemsJson == null ? "" : itemsJson);
            HttpRequest req = proxy("/items", 10)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(o.toString()))
                .build();
            HTTP.sendAsync(req, HttpResponse.BodyHandlers.ofString()).whenComplete((r, t) -> {
                if (t != null || r.statusCode() >= 500 || r.statusCode() == 429) onRetry.run();
            });
        } catch (Exception ignored) { fishmod.utils.debug.FishDiag.fail("HypixelApi.110", "uploadItems failed", ignored);}
    }

    public static void uploadScale(String uuidNoDashes, float x, float y, float z, String model) {
        try {
            JsonObject o = new JsonObject();
            o.addProperty("uuid", uuidNoDashes);
            o.addProperty("scale", x + "," + y + "," + z + (model == null || model.equals("PLAYER") ? "" : "," + model));
            HttpRequest req = proxy("/scale", 10)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(o.toString()))
                .build();
            HTTP.sendAsync(req, HttpResponse.BodyHandlers.ofString());
        } catch (Exception ignored) { fishmod.utils.debug.FishDiag.fail("HypixelApi.106", "uploadScale failed", ignored);}
    }

    public static java.util.concurrent.CompletableFuture<Boolean> uploadCape(String uuidNoDashes, String pngBase64) {
        try {
            JsonObject o = new JsonObject();
            o.addProperty("uuid", uuidNoDashes);
            o.addProperty("png", pngBase64 == null ? "" : pngBase64);
            HttpRequest req = proxy("/cape", 15)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(o.toString()))
                .build();
            return HTTP.sendAsync(req, HttpResponse.BodyHandlers.ofString())
                .thenApply(r -> r.statusCode() == 200)
                .exceptionally(t -> false);
        } catch (Exception ignored) { fishmod.utils.debug.FishDiag.fail("HypixelApi.cape1", "uploadCape failed", ignored);}
        return java.util.concurrent.CompletableFuture.completedFuture(false);
    }

    public static void fetchCape(String hash, java.util.function.Consumer<byte[]> cb) {
        try {
            fishmod.utils.Http.sendAsync(proxyGet("/cape?h=" + hash, 10), HttpResponse.BodyHandlers.ofByteArray()).whenComplete((r, t) -> {
                try {
                    cb.accept(t == null && r != null && r.statusCode() == 200 ? r.body() : null);
                } catch (Exception e) { fishmod.utils.debug.FishDiag.fail("HypixelApi.cape2", "fetchCape callback failed", e); }
            });
        } catch (Exception e) { fishmod.utils.debug.FishDiag.fail("HypixelApi.cape3", "fetchCape failed", e); cb.accept(null); }
    }

    public interface SyncCallback {
        void onData(long version, Map<String, String> nicks, Map<String, String> items, Map<String, String> scales, Map<String, String> badges, java.util.Set<String> blocked, Map<String, Long> cleared, Map<String, String> capes);
    }

    public static void fetchSync(java.util.Collection<String> uuidsNoDashes, long version, SyncCallback cb) {
        if (uuidsNoDashes == null || uuidsNoDashes.isEmpty()) { cb.onData(version, null, null, null, null, null, null, null); return; }
        try {
            String q = String.join(",", uuidsNoDashes);
            HttpRequest req = proxyGet("/sync?since=" + version + "&uuids=" + q, 10);
            HTTP.sendAsync(req, HttpResponse.BodyHandlers.ofString()).thenAccept(r -> {
                try {
                    String body = r.body();
                    com.google.gson.JsonElement el = body == null || body.isBlank() ? null : JsonParser.parseString(body);
                    if (el == null || !el.isJsonObject()) { cb.onData(version, null, null, null, null, null, null, null); return; }
                    JsonObject root = el.getAsJsonObject();
                    if (!root.has("success") || !root.get("success").getAsBoolean()) { cb.onData(version, null, null, null, null, null, null, null); return; }
                    long ver = root.has("version") ? root.get("version").getAsLong() : version;
                    if (!root.has("changed") || !root.get("changed").getAsBoolean()) { cb.onData(ver, null, null, null, null, null, null, null); return; }
                    cb.onData(ver, parseStringMap(root, "nicks"), parseStringMap(root, "items"), parseStringMap(root, "scales"), parseStringMap(root, "badges"), parseStringSet(root, "blocked"), parseLongMap(root, "cleared"), parseStringMap(root, "capes"));
                } catch (Exception ignored) { fishmod.utils.debug.FishDiag.fail("HypixelApi.107", "fetchSync failed", ignored); cb.onData(version, null, null, null, null, null, null, null); }
            }).exceptionally(t -> { fishmod.utils.debug.FishDiag.fail("HypixelApi.108", "fetchSync request future failed", t); cb.onData(version, null, null, null, null, null, null, null); return null; });
        } catch (Exception e) { fishmod.utils.debug.FishDiag.fail("HypixelApi.109", "fetchSync failed", e); cb.onData(version, null, null, null, null, null, null, null); }
    }

        private static java.util.Set<String> parseStringSet(JsonObject root, String key) {
        java.util.Set<String> out = new java.util.HashSet<>();
        if (root.has(key) && root.get(key).isJsonArray()) for (var el : root.getAsJsonArray(key)) out.add(el.getAsString());
        return out;
    }

    private static Map<String, Long> parseLongMap(JsonObject root, String key) {
        Map<String, Long> out = new java.util.HashMap<>();
        if (root.has(key) && root.get(key).isJsonObject())
            for (var e : root.getAsJsonObject(key).entrySet()) out.put(e.getKey(), e.getValue().getAsLong());
        return out;
    }

public static void fetchBadgeDefs(java.util.function.Consumer<java.util.List<fishmod.cosmetic.badge.BadgeDef>> cb) {
        try {
            HttpRequest req = proxyGet("/badge-defs", 10);
            HTTP.sendAsync(req, HttpResponse.BodyHandlers.ofString()).thenAccept(r -> {
                java.util.List<fishmod.cosmetic.badge.BadgeDef> out = new java.util.ArrayList<>();
                if (r.statusCode() < 200 || r.statusCode() >= 300) { cb.accept(out); return; }
                try {
                    JsonObject root = JsonParser.parseString(r.body()).getAsJsonObject();
                    if (root.has("success") && root.get("success").getAsBoolean() && root.has("badges")) {
                        for (var el : root.getAsJsonArray("badges")) {
                            JsonObject o = el.getAsJsonObject();
                            String color = o.has("color") ? o.get("color").getAsString() : "#FFFFFF";
                            int rgb;
                            try { rgb = Integer.parseInt(color.replace("#", ""), 16); } catch (Exception e) { fishmod.utils.debug.FishDiag.fail("HypixelApi.133", "fetchBadgeDefs failed", e); rgb = 0xFFFFFF; }
                            String symbol = o.has("symbol") ? o.get("symbol").getAsString() : "";
                            symbol = VS_PAT.matcher(symbol).replaceAll("");
                            out.add(new fishmod.cosmetic.badge.BadgeDef(
                                o.get("id").getAsString(),
                                o.has("name") ? o.get("name").getAsString() : o.get("id").getAsString(),
                                symbol,
                                rgb,
                                o.has("order") ? o.get("order").getAsInt() : 0
                            ));
                        }
                    } else if (r.statusCode() >= 200 && r.statusCode() < 300) {
                        fishmod.utils.debug.FishDiag.fail("HypixelApi.114", "fetchBadgeDefs response has no badges");
                    }
                } catch (Exception ignored) { fishmod.utils.debug.FishDiag.fail("HypixelApi.111", "fetchBadgeDefs failed", ignored);}
                cb.accept(out);
            }).exceptionally(t -> { fishmod.utils.debug.FishDiag.fail("HypixelApi.112", "fetchBadgeDefs request future failed", t); cb.accept(java.util.List.of()); return null; });
        } catch (Exception e) { fishmod.utils.debug.FishDiag.fail("HypixelApi.113", "fetchBadgeDefs failed", e); cb.accept(java.util.List.of()); }
    }

    private static Map<String, String> parseStringMap(JsonObject root, String key) {
        Map<String, String> out = new HashMap<>();
        if (root.has(key) && root.get(key).isJsonObject())
            for (var e : root.getAsJsonObject(key).entrySet())
                if (e.getValue() != null && !e.getValue().isJsonNull())
                    out.put(e.getKey(), e.getValue().getAsString());
        return out;
    }

    private static volatile JsonObject localMemberCache = null;
    private static volatile long localMemberAt = 0;
    private static volatile long localMemberFailAt = 0;
    private static final Object LOCAL_MEMBER_LOCK = new Object();
    private static boolean localMemberFetchInProgress = false;
    private static List<java.util.function.Consumer<JsonObject>> localMemberWaiters = null;

    public static void getLocalMember(Minecraft mc, java.util.function.Consumer<JsonObject> cb) {
        if (mc.player == null) { cb.accept(null); return; }
        long now = System.currentTimeMillis();
        if (now - localMemberAt < 60 * 1000L) { cb.accept(localMemberCache); return; }
        if (now - localMemberFailAt < 60 * 1000L) { cb.accept(localMemberCache); return; }

        synchronized (LOCAL_MEMBER_LOCK) {
            if (localMemberFetchInProgress) {
                if (localMemberWaiters == null) localMemberWaiters = new ArrayList<>();
                localMemberWaiters.add(cb);
                return;
            }
            localMemberFetchInProgress = true;
        }

        String uuid = mc.player.getUUID().toString().replace("-", "");
        HttpRequest req;
        try {
            req = proxyGet("/skyblock/profiles?uuid=" + uuid, 10);
        } catch (Exception e) { fishmod.utils.debug.FishDiag.fail("HypixelApi.134", "getLocalMember failed", e);
            finishLocalMemberFetch(null, false);
            cb.accept(null);
            return;
        }
        HTTP.sendAsync(req, HttpResponse.BodyHandlers.ofString()).thenAccept(r -> {
            JsonObject member = null;
            String body = r.body();
            if (body == null || !body.stripLeading().startsWith("{")) {
                fishmod.utils.debug.FishDebug.LOGGER.debug("[HypixelApi] getLocalMember non-JSON HTTP {}", r.statusCode());
            } else try {
                JsonObject root = JsonParser.parseString(body).getAsJsonObject();
                if (root.has("success") && root.get("success").getAsBoolean())
                    member = findSelectedMember(root, uuid);
            } catch (Exception ignored) { fishmod.utils.debug.FishDiag.fail("HypixelApi.115", "getLocalMember failed", ignored);}
            JsonObject fm = member;
            mc.execute(() -> { try { cb.accept(fm); } finally { finishLocalMemberFetch(fm, true); } });
        }).exceptionally(t -> { fishmod.utils.debug.FishDiag.fail("HypixelApi.116", "getLocalMember request future failed", t); mc.execute(() -> { try { cb.accept(null); } finally { finishLocalMemberFetch(null, false); } }); return null; });
    }

    private static void finishLocalMemberFetch(JsonObject result, boolean success) {
        List<java.util.function.Consumer<JsonObject>> waiters;
        synchronized (LOCAL_MEMBER_LOCK) {
            if (success) {
                localMemberCache = result;
                localMemberAt = System.currentTimeMillis();
                localMemberFailAt = 0;
            } else {
                localMemberFailAt = System.currentTimeMillis();
            }
            localMemberFetchInProgress = false;
            waiters = localMemberWaiters;
            localMemberWaiters = null;
        }
        if (waiters != null) for (java.util.function.Consumer<JsonObject> w : waiters) {
            try { w.accept(result); } catch (Throwable t) { fishmod.utils.debug.FishDiag.fail("HypixelApi.116b", "local member waiter threw", t); }
        }
    }

    public static void getEconomyByName(Minecraft mc, String ign, EconomyCallback cb) {
        java.util.concurrent.CompletableFuture.runAsync(() -> {
            try {
                String uuid = resolveUuidBlocking(ign);
                if (uuid == null) { cb.onData(-1, -1, null); return; }
                HttpRequest req = proxyGet("/skyblock/profiles?uuid=" + uuid, 12);
                HttpResponse<String> r = HTTP.send(req, HttpResponse.BodyHandlers.ofString());
                double bank = -1, purse = -1; String corpses = null;
                JsonObject root = JsonParser.parseString(r.body()).getAsJsonObject();
                if (root.has("profiles") && !root.get("profiles").isJsonNull()) {
                    JsonObject chosen = findSelectedProfile(root);
                    if (chosen != null) {
                        if (chosen.has("banking") && chosen.getAsJsonObject("banking").has("balance"))
                            bank = chosen.getAsJsonObject("banking").get("balance").getAsDouble();
                        JsonObject member = chosen.getAsJsonObject("members").getAsJsonObject(uuid);
                        if (member.has("currencies") && member.getAsJsonObject("currencies").has("coin_purse"))
                            purse = member.getAsJsonObject("currencies").get("coin_purse").getAsDouble();
                        else if (member.has("coin_purse")) purse = member.get("coin_purse").getAsDouble();
                        if (member.has("glacite_player_data"))
                            corpses = formatCorpses(member.getAsJsonObject("glacite_player_data").get("corpses_looted"));
                    }
                }
                cb.onData(bank, purse, corpses);
            } catch (Exception ex) { fishmod.utils.debug.FishDiag.fail("HypixelApi.117", "getEconomyByName failed", ex);
                fishmod.utils.debug.FishDebug.LOGGER.warn("[Economy] error: {}", ex.toString());
                cb.onData(-1, -1, null);
            }
        }, API_EXECUTOR);
    }

    private static String formatCorpses(JsonElement el) {
        if (el == null || el.isJsonNull()) return "0";
        try {
            if (el.isJsonObject()) {
                JsonObject o = el.getAsJsonObject();
                long total = 0;
                StringBuilder sb = new StringBuilder();
                for (Map.Entry<String, JsonElement> e : o.entrySet()) {
                    long v = e.getValue().getAsLong();
                    total += v;
                    String t = e.getKey();
                    String abbr = t.isEmpty() ? "?" : t.substring(0, 1).toUpperCase();
                    if (sb.length() > 0) sb.append(", ");
                    sb.append(v).append(abbr);
                }
                sb.append(" (total ").append(total).append(")");
                return sb.toString();
            }
            return el.getAsString();
        } catch (Exception e) { fishmod.utils.debug.FishDiag.fail("HypixelApi.118", "formatCorpses failed", e); return "0"; }
    }

    public static void dumpEconomy(Minecraft mc) {
        if (mc.player == null) return;
        String uuid = mc.player.getUUID().toString().replace("-", "");
        mc.schedule(() -> FishUtil.addChatMessage(Component.literal("§7Fetching profile economy fields...")));
        HttpRequest req;
        try {
            req = proxyGet("/skyblock/profiles?uuid=" + uuid, 10);
        } catch (Exception e) { fishmod.utils.debug.FishDiag.fail("HypixelApi.119", "dumpEconomy failed", e); return; }
        HTTP.sendAsync(req, HttpResponse.BodyHandlers.ofString()).thenAccept(r -> {
            try {
                JsonObject root = JsonParser.parseString(r.body()).getAsJsonObject();
                for (JsonElement pe : root.getAsJsonArray("profiles")) {
                    JsonObject profile = pe.getAsJsonObject();
                    if (!profile.has("selected") || !profile.get("selected").getAsBoolean()) continue;
                    JsonObject member = profile.getAsJsonObject("members").getAsJsonObject(uuid);
                    mc.schedule(() -> {
                        FishUtil.addChatMessage(Component.literal("§b--- Economy dump ---"));
                        if (profile.has("banking") && profile.getAsJsonObject("banking").has("balance"))
                            FishUtil.addChatMessage(Component.literal("§7banking.balance = §f" + profile.getAsJsonObject("banking").get("balance")));
                        else FishUtil.addChatMessage(Component.literal("§7banking.balance = §cmissing"));
                        if (member.has("coin_purse")) FishUtil.addChatMessage(Component.literal("§7coin_purse = §f" + member.get("coin_purse")));
                        if (member.has("currencies")) {
                            JsonObject cur = member.getAsJsonObject("currencies");
                            FishUtil.addChatMessage(Component.literal("§7currencies keys = §f" + cur.keySet()));
                            if (cur.has("coin_purse")) FishUtil.addChatMessage(Component.literal("§7currencies.coin_purse = §f" + cur.get("coin_purse")));
                        }
                        if (member.has("glacite_player_data")) {
                            JsonObject g = member.getAsJsonObject("glacite_player_data");
                            FishUtil.addChatMessage(Component.literal("§7glacite_player_data keys = §f" + g.keySet()));
                            if (g.has("corpses")) FishUtil.addChatMessage(Component.literal("§7glacite.corpses = §f" + g.get("corpses")));
                        } else {
                            FishUtil.addChatMessage(Component.literal("§7glacite_player_data = §cmissing"));
                        }
                        FishUtil.addChatMessage(Component.literal("§7member top keys = §f" + member.keySet()));
                        FishUtil.addChatMessage(Component.literal("§b--- End ---"));
                    });
                    return;
                }
            } catch (Exception e) { fishmod.utils.debug.FishDiag.fail("HypixelApi.120", "dumpEconomy failed", e);
                mc.schedule(() -> FishUtil.addChatMessage(Component.literal("§cdump error: " + e.getMessage())));
            }
        });
    }

    public static String xpToNextLevel(long xp) {
        for (int i = 0; i < CATA_XP_TABLE.length - 1; i++) {
            if (xp < CATA_XP_TABLE[i + 1]) {
                long needed = CATA_XP_TABLE[i + 1] - xp;
                if (needed >= 1_000_000) return String.format("%.2fm", needed / 1_000_000.0);
                if (needed >= 1_000)     return String.format("%.1fk", needed / 1_000.0);
                return String.valueOf(needed);
            }
        }
        long overflow = xp - CATA_XP_TABLE[CATA_XP_TABLE.length - 1];
        long needed = CATA_OVERFLOW_XP_PER_LEVEL - (overflow % CATA_OVERFLOW_XP_PER_LEVEL);
        if (needed >= 1_000_000) return String.format("%.2fm", needed / 1_000_000.0);
        if (needed >= 1_000)     return String.format("%.1fk", needed / 1_000.0);
        return String.valueOf(needed);
    }

    public static String formatLevel(long xp) {
        for (int i = CATA_XP_TABLE.length - 1; i >= 0; i--) {
            if (xp >= CATA_XP_TABLE[i]) {
                if (i == CATA_XP_TABLE.length - 1) {
                    double overflow = (double)(xp - CATA_XP_TABLE[i]) / (double) CATA_OVERFLOW_XP_PER_LEVEL;
                    return String.format("%.2f", i + overflow);
                }
                double progress = (double)(xp - CATA_XP_TABLE[i]) / (CATA_XP_TABLE[i + 1] - CATA_XP_TABLE[i]);
                return String.format("%d.%02d", i, (int)(progress * 100));
            }
        }
        return "0.00";
    }

    public interface PetCallback { void onData(PetInfo p); }

    public static final class PetInfo {
        public boolean ok = false;
        public String name;
        public String tier;
        public int level;
        public boolean maxed;
        public int overflowLevel = -1;
        public double xpIntoLevel = -1, xpForNext = -1;
        public float pct = -1;
    }

    private static String petTypeToName(String type) {
        String[] parts = type.toLowerCase().split("_");
        StringBuilder sb = new StringBuilder();
        for (String p : parts) {
            if (p.isEmpty()) continue;
            if (sb.length() > 0) sb.append(' ');
            sb.append(Character.toUpperCase(p.charAt(0))).append(p.substring(1));
        }
        return sb.toString();
    }

    private static final long[] TAMING_XP = {
        0L,50L,175L,375L,675L,1175L,1925L,2925L,4425L,6425L,
        9925L,14_925L,22_425L,32_425L,47_425L,67_425L,97_425L,147_425L,222_425L,322_425L,
        522_425L,822_425L,1_222_425L,1_722_425L,2_322_425L,3_022_425L,3_822_425L,4_722_425L,5_722_425L,6_822_425L,
        8_022_425L,9_322_425L,10_722_425L,12_222_425L,13_822_425L,15_522_425L,17_322_425L,19_222_425L,21_222_425L,23_322_425L,
        25_522_425L,27_822_425L,30_222_425L,32_722_425L,35_322_425L,38_072_425L,40_972_425L,44_072_425L,47_372_425L,50_872_425L,
        54_572_425L,58_472_425L,62_572_425L,66_872_425L,71_372_425L,76_072_425L,80_972_425L,86_072_425L,91_372_425L,96_872_425L,
        102_572_425L
    };
    private static final java.util.Map<String,Integer> PET_ITEM_BONUS = java.util.Map.ofEntries(
        java.util.Map.entry("PET_ITEM_ALL_SKILLS_BOOST_COMMON",25), java.util.Map.entry("PET_ITEM_ALL_SKILLS_BOOST_RARE",35),
        java.util.Map.entry("PET_ITEM_ALL_SKILLS_BOOST_EPIC",50),
        java.util.Map.entry("PET_ITEM_COMBAT_SKILL_BOOST_COMMON",20), java.util.Map.entry("PET_ITEM_COMBAT_SKILL_BOOST_UNCOMMON",30),
        java.util.Map.entry("PET_ITEM_COMBAT_SKILL_BOOST_RARE",40), java.util.Map.entry("PET_ITEM_COMBAT_SKILL_BOOST_EPIC",50),
        java.util.Map.entry("PET_ITEM_FARMING_SKILL_BOOST_COMMON",20), java.util.Map.entry("PET_ITEM_FARMING_SKILL_BOOST_UNCOMMON",30),
        java.util.Map.entry("PET_ITEM_FARMING_SKILL_BOOST_RARE",40), java.util.Map.entry("PET_ITEM_FARMING_SKILL_BOOST_EPIC",50),
        java.util.Map.entry("PET_ITEM_FISHING_SKILL_BOOST_COMMON",20), java.util.Map.entry("PET_ITEM_FISHING_SKILL_BOOST_UNCOMMON",30),
        java.util.Map.entry("PET_ITEM_FISHING_SKILL_BOOST_RARE",40), java.util.Map.entry("PET_ITEM_FISHING_SKILL_BOOST_EPIC",50),
        java.util.Map.entry("PET_ITEM_MINING_SKILL_BOOST_COMMON",20), java.util.Map.entry("PET_ITEM_MINING_SKILL_BOOST_UNCOMMON",30),
        java.util.Map.entry("PET_ITEM_MINING_SKILL_BOOST_RARE",40), java.util.Map.entry("PET_ITEM_MINING_SKILL_BOOST_EPIC",50),
        java.util.Map.entry("PET_ITEM_FORAGING_SKILL_BOOST_COMMON",20), java.util.Map.entry("PET_ITEM_FORAGING_SKILL_BOOST_UNCOMMON",30),
        java.util.Map.entry("PET_ITEM_FORAGING_SKILL_BOOST_RARE",40), java.util.Map.entry("PET_ITEM_FORAGING_SKILL_BOOST_EPIC",50)
    );
    private static final java.util.Map<String,Integer> BEASTMASTER_TIER =
        java.util.Map.of("BRONZE",30,"SILVER",35,"GOLD",40,"DIAMOND",45);

    public static void getActivePet(Minecraft mc, PetCallback cb) {
        if (mc.player == null) { cb.onData(new PetInfo()); return; }
        final String uuid = mc.player.getUUID().toString().replace("-", "");
        HttpRequest req;
        try {
            req = proxyGet("/skyblock/profiles?uuid=" + uuid, 10);
        } catch (Exception e) { fishmod.utils.debug.FishDiag.fail("HypixelApi.121", "getActivePet failed", e); cb.onData(new PetInfo()); return; }

        HTTP.sendAsync(req, HttpResponse.BodyHandlers.ofString()).thenAccept(r -> {
            PetInfo info = new PetInfo();
            try {
                JsonObject root = JsonParser.parseString(r.body()).getAsJsonObject();
                if (root.has("profiles") && !root.get("profiles").isJsonNull()) {
                    for (JsonElement pe : root.getAsJsonArray("profiles")) {
                        JsonObject profile = pe.getAsJsonObject();
                        if (!profile.has("selected") || !profile.get("selected").getAsBoolean()) continue;
                        JsonObject member = profile.getAsJsonObject("members").getAsJsonObject(uuid);
                        applyPetMultipliers(profile, member);
                        JsonObject active = null;
                        if (member.has("pets_data") && member.getAsJsonObject("pets_data").has("pets")) {
                            for (JsonElement q : member.getAsJsonObject("pets_data").getAsJsonArray("pets")) {
                                JsonObject pet = q.getAsJsonObject();
                                if (pet.has("active") && pet.get("active").getAsBoolean()) { active = pet; break; }
                            }
                        }
                        if (active != null && active.has("type")) {
                            String type = active.get("type").getAsString();
                            String tier = active.has("tier") ? active.get("tier").getAsString() : "LEGENDARY";
                            double exp  = active.has("exp") ? active.get("exp").getAsDouble() : 0;
                            fishmod.features.hud.OverflowPetLevels.Rarity rar = petRarity(tier);
                            int maxLevel = "GOLDEN_DRAGON".equals(type) ? 200 : 100;
                            double remaining = exp;
                            int level = 1;
                            double cost = fishmod.features.hud.OverflowPetLevels.getXpForLevel(0, rar);
                            while (remaining >= cost && level < 1000) {
                                remaining -= cost; level++;
                                cost = fishmod.features.hud.OverflowPetLevels.getXpForLevel(level - 1, rar);
                            }
                            info.name = petTypeToName(type);
                            info.tier = tier;
                            info.overflowLevel = level;
                            info.maxed = level >= maxLevel;
                            info.level = Math.min(level, maxLevel);
                            info.xpIntoLevel = remaining;
                            info.xpForNext = cost;
                            info.pct = cost > 0 ? (float)(remaining / cost * 100.0) : 0f;
                            info.ok = true;
                        }
                        break;
                    }
                }
            } catch (Exception ignored) { if (!(ignored instanceof com.google.gson.JsonParseException)) fishmod.utils.debug.FishDiag.fail("HypixelApi.122", "getActivePet failed", ignored);}
            mc.execute(() -> cb.onData(info));
        }).exceptionally(t -> { fishmod.utils.debug.FishDiag.fail("HypixelApi.123", "getActivePet request future failed", t); mc.execute(() -> cb.onData(new PetInfo())); return null; });
    }

    private static void applyPetMultipliers(JsonObject profile, JsonObject member) {
        try {
            if (member.has("player_data")) {
                JsonObject pd = member.getAsJsonObject("player_data");
                if (pd.has("experience") && pd.getAsJsonObject("experience").has("SKILL_TAMING")) {
                    long xp = (long) pd.getAsJsonObject("experience").get("SKILL_TAMING").getAsDouble();
                    for (int i = TAMING_XP.length - 1; i >= 0; i--) if (xp >= TAMING_XP[i]) { FishSettings.petXpTamingLevel = i; break; }
                }
            }
            int petItem = 0;
            if (member.has("pets_data") && member.getAsJsonObject("pets_data").has("pets")) {
                for (JsonElement q : member.getAsJsonObject("pets_data").getAsJsonArray("pets")) {
                    JsonObject pet = q.getAsJsonObject();
                    if (pet.has("active") && pet.get("active").getAsBoolean()
                            && pet.has("heldItem") && !pet.get("heldItem").isJsonNull()) {
                        petItem = PET_ITEM_BONUS.getOrDefault(pet.get("heldItem").getAsString(), 0);
                        break;
                    }
                }
            }
            FishSettings.petXpPetItemBonus = petItem;
            FishSettings.petXpBeastmasterBonus = detectBeastmaster(member);
            boolean cookie = false;
            if (member.has("profile")) {
                JsonObject mp = member.getAsJsonObject("profile");
                if (mp.has("booster_cookie_expires_at")) cookie = mp.get("booster_cookie_expires_at").getAsLong() > System.currentTimeMillis();
                else if (mp.has("cookie_buff_active")) cookie = mp.get("cookie_buff_active").getAsBoolean();
            }
            FishSettings.petXpBoosterCookie = cookie;
        } catch (Exception ignored) { fishmod.utils.debug.FishDiag.fail("HypixelApi.124", "applyPetMultipliers failed", ignored);}
    }

    private static int detectBeastmaster(JsonObject member) {
        try {
            if (!member.has("accessory_bag_storage")) return 0;
            JsonObject abs = member.getAsJsonObject("accessory_bag_storage");
            if (!abs.has("bag_storage")) return 0;
            JsonObject bag = abs.getAsJsonObject("bag_storage");
            if (!bag.has("data")) return 0;
            String b64 = bag.get("data").getAsString();
            if (b64.isEmpty()) return 0;
            byte[] bytes = java.util.Base64.getDecoder().decode(b64);
            CompoundTag rootNbt = NbtIo.readCompressed(new ByteArrayInputStream(bytes), NbtAccounter.unlimitedHeap());
            ListTag listItems = rootNbt.getList("i").orElse(null);
            if (listItems == null) return 0;
            int best = 0;
            for (int i = 0; i < listItems.size(); i++) {
                CompoundTag item = listItems.getCompound(i).orElse(null);
                if (item == null || item.isEmpty()) continue;
                String id = getItemId(item);
                if (id == null || !id.contains("BEASTMASTER_CREST")) continue;
                for (Map.Entry<String,Integer> e : BEASTMASTER_TIER.entrySet())
                    if (id.endsWith(e.getKey()) && e.getValue() > best) best = e.getValue();
            }
            return best;
        } catch (Exception ignored) { fishmod.utils.debug.FishDiag.fail("HypixelApi.125", "detectBeastmaster failed", ignored);}
        return 0;
    }

    public static void dumpGarden(Minecraft mc) {
        if (mc.player == null) return;
        String uuid = mc.player.getUUID().toString().replace("-", "");
        mc.schedule(() -> FishUtil.addChatMessage(Component.literal("§7Fetching garden...")));
        CompletableFuture.runAsync(() -> {
            try {
                HttpRequest pr = proxyGet("/skyblock/profiles?uuid=" + uuid, 12);
                JsonObject root = JsonParser.parseString(HTTP.send(pr, HttpResponse.BodyHandlers.ofString()).body()).getAsJsonObject();
                JsonObject chosenProfile = findSelectedProfile(root);
                String profileId = chosenProfile != null && chosenProfile.has("profile_id") ? chosenProfile.get("profile_id").getAsString() : null;
                if (profileId == null) { mc.schedule(() -> FishUtil.addChatMessage(Component.literal("§cno profile"))); return; }
                HttpRequest gr = proxyGet("/skyblock/garden?profile=" + profileId, 12);
                String body = HTTP.send(gr, HttpResponse.BodyHandlers.ofString()).body();
                JsonObject g = JsonParser.parseString(body).getAsJsonObject();
                JsonObject garden = g.has("garden") && g.get("garden").isJsonObject() ? g.getAsJsonObject("garden") : g;
                mc.schedule(() -> {
                    FishUtil.addChatMessage(Component.literal("§b--- Garden keys ---"));
                    FishUtil.addChatMessage(Component.literal("§7top: §f" + garden.keySet()));
                    for (String k : new String[]{"commission_data","resources_collected","crop_milestones","unlocked_plots_ids"}) {
                        if (garden.has(k) && garden.get(k).isJsonObject())
                            FishUtil.addChatMessage(Component.literal("§7" + k + ": §f" + garden.getAsJsonObject(k)));
                        else if (garden.has(k))
                            FishUtil.addChatMessage(Component.literal("§7" + k + ": §f" + garden.get(k)));
                    }
                });
            } catch (Exception ex) { fishmod.utils.debug.FishDiag.fail("HypixelApi.126", "dumpGarden failed", ex);
                mc.schedule(() -> FishUtil.addChatMessage(Component.literal("§cgarden err: " + ex)));
            }
        }, API_EXECUTOR);
    }

    private static final long[] SKILL_XP = new long[61];
    static {
        int[] per = {50,125,200,300,500,750,1000,1500,2000,3500,5000,7500,10000,15000,20000,30000,
            50000,75000,100000,200000,300000,400000,500000,600000,700000,800000,900000,1000000,
            1100000,1200000,1300000,1400000,1500000,1600000,1700000,1800000,1900000,2000000,2100000,
            2200000,2300000,2400000,2500000,2600000,2750000,2900000,3100000,3400000,3700000,4000000,
            4300000,4600000,4900000,5200000,5500000,5800000,6100000,6400000,6700000,7000000};
        long c = 0;
        for (int i = 0; i < per.length; i++) { c += per[i]; SKILL_XP[i + 1] = c; }
    }
    private static final long SKILL_OVERFLOW_PER_LEVEL = 7_000_000L;

    private static double skillLevelOverflow(long xp) {
        int lvl = 0;
        for (int i = SKILL_XP.length - 1; i >= 0; i--) if (xp >= SKILL_XP[i]) { lvl = i; break; }
        if (lvl >= 60) return 60 + (xp - SKILL_XP[60]) / (double) SKILL_OVERFLOW_PER_LEVEL;
        long into = xp - SKILL_XP[lvl];
        long need = SKILL_XP[lvl + 1] - SKILL_XP[lvl];
        return lvl + (need > 0 ? (double) into / need : 0.0);
    }

    public interface IntCallback { void onData(int value); }

    private static void collectNumbersByKey(JsonElement el, String needle, java.util.Map<String, Integer> out) {
        if (el == null) return;
        if (el.isJsonObject()) {
            for (Map.Entry<String, JsonElement> e : el.getAsJsonObject().entrySet()) {
                JsonElement v = e.getValue();
                if (e.getKey().toLowerCase().contains(needle) && v.isJsonPrimitive() && v.getAsJsonPrimitive().isNumber())
                    out.put(e.getKey(), v.getAsInt());
                collectNumbersByKey(v, needle, out);
            }
        } else if (el.isJsonArray()) {
            for (JsonElement c : el.getAsJsonArray()) collectNumbersByKey(c, needle, out);
        }
    }

    private static final String[] NUCLEUS_CRYSTALS =
        {"amber_crystal", "amethyst_crystal", "jade_crystal", "sapphire_crystal", "topaz_crystal"};

    private static int pickNucleusRuns(JsonObject member) {
        try {
            JsonObject crystals = member.getAsJsonObject("mining_core").getAsJsonObject("crystals");
            int min = Integer.MAX_VALUE;
            for (String c : NUCLEUS_CRYSTALS) {
                if (crystals.has(c) && crystals.getAsJsonObject(c).has("total_placed"))
                    min = Math.min(min, crystals.getAsJsonObject(c).get("total_placed").getAsInt());
                else { min = -1; break; }
            }
            if (min >= 0 && min != Integer.MAX_VALUE) return min;
        } catch (Exception ignored) {}
        try {
            JsonObject comp = member.getAsJsonObject("leveling").getAsJsonObject("completions");
            if (comp.has("NUCLEUS_RUNS")) return comp.get("NUCLEUS_RUNS").getAsInt();
        } catch (Exception ignored) {}
        return -1;
    }

    public static void dumpNucleus(Minecraft mc) {
        if (mc.player == null) return;
        String uuid = mc.player.getUUID().toString().replace("-", "");
        mc.schedule(() -> FishUtil.addChatMessage(Component.literal("§7Searching nucleus/crystal fields...")));
        CompletableFuture.runAsync(() -> {
            try {
                HttpRequest req = proxyGet("/skyblock/profiles?uuid=" + uuid, 12);
                JsonObject root = JsonParser.parseString(HTTP.send(req, HttpResponse.BodyHandlers.ofString()).body()).getAsJsonObject();
                JsonObject chosen = findSelectedProfile(root);
                if (chosen == null) { mc.schedule(() -> FishUtil.addChatMessage(Component.literal("§cno profile"))); return; }
                JsonObject member = chosen.getAsJsonObject("members").getAsJsonObject(uuid);
                java.util.Map<String, Integer> nuc = new java.util.LinkedHashMap<>();
                collectNumbersByKey(member, "nucleus", nuc);
                java.util.Map<String, Integer> cry = new java.util.LinkedHashMap<>();
                collectNumbersByKey(member, "crystal", cry);
                mc.schedule(() -> {
                    FishUtil.addChatMessage(Component.literal("§b--- nucleus keys ---"));
                    if (nuc.isEmpty()) FishUtil.addChatMessage(Component.literal("§7(none)"));
                    nuc.forEach((k, v) -> FishUtil.addChatMessage(Component.literal("§7" + k + ": §f" + v)));
                    FishUtil.addChatMessage(Component.literal("§b--- crystal keys ---"));
                    cry.forEach((k, v) -> FishUtil.addChatMessage(Component.literal("§7" + k + ": §f" + v)));
                });
            } catch (Exception ex) { fishmod.utils.debug.FishDiag.fail("HypixelApi.127", "dumpNucleus failed", ex);
                mc.schedule(() -> FishUtil.addChatMessage(Component.literal("§cnuc dump err: " + ex)));
            }
        }, API_EXECUTOR);
    }

    public static void getNucleusRuns(Minecraft mc, String ign, IntCallback rawCb) {
        IntCallback cb = v -> mc.execute(() -> rawCb.onData(v));
        CompletableFuture.runAsync(() -> {
            String uuid = resolveUuidBlocking(ign);
            if (uuid == null) { cb.onData(-1); return; }
            try {
                HttpRequest req = proxyGet("/skyblock/profiles?uuid=" + uuid, 12);
                JsonObject root = JsonParser.parseString(HTTP.send(req, HttpResponse.BodyHandlers.ofString()).body()).getAsJsonObject();
                int runs = -1;
                if (root.has("profiles") && !root.get("profiles").isJsonNull()) {
                    JsonObject chosen = findSelectedProfile(root);
                    if (chosen != null) {
                        JsonObject member = chosen.getAsJsonObject("members").getAsJsonObject(uuid);
                        runs = pickNucleusRuns(member);
                    }
                }
                cb.onData(runs);
            } catch (Exception ex) { fishmod.utils.debug.FishDiag.fail("HypixelApi.128", "getNucleusRuns failed", ex);
                fishmod.utils.debug.FishDebug.LOGGER.warn("[Nucleus] error: {}", ex.toString());
                cb.onData(-1);
            }
        }, API_EXECUTOR);
    }

    public interface ProfileStatsCallback { void onData(double sbLevel, double farmingLevel); }

    public static void getProfileStats(Minecraft mc, String ign, ProfileStatsCallback rawCb) {
        ProfileStatsCallback cb = (sb, farm) -> mc.execute(() -> rawCb.onData(sb, farm));
        CompletableFuture.runAsync(() -> {
            String uuid = resolveUuidBlocking(ign);
            if (uuid == null) { cb.onData(-1, -1); return; }
            try {
                HttpRequest req = proxyGet("/skyblock/profiles?uuid=" + uuid, 12);
                HttpResponse<String> r = HTTP.send(req, HttpResponse.BodyHandlers.ofString());
                JsonObject root = JsonParser.parseString(r.body()).getAsJsonObject();
                double sb = -1, farm = -1;
                if (root.has("profiles") && !root.get("profiles").isJsonNull()) {
                    JsonObject chosen = findSelectedProfile(root);
                    if (chosen != null) {
                        JsonObject member = chosen.getAsJsonObject("members").getAsJsonObject(uuid);
                        if (member.has("leveling") && member.getAsJsonObject("leveling").has("experience"))
                            sb = member.getAsJsonObject("leveling").get("experience").getAsDouble() / 100.0;
                        if (member.has("player_data")) {
                            JsonObject pd = member.getAsJsonObject("player_data");
                            if (pd.has("experience") && pd.getAsJsonObject("experience").has("SKILL_FARMING"))
                                farm = skillLevelOverflow((long) pd.getAsJsonObject("experience").get("SKILL_FARMING").getAsDouble());
                        }
                    }
                }
                cb.onData(sb, farm);
            } catch (Exception ex) { fishmod.utils.debug.FishDiag.fail("HypixelApi.129", "getProfileStats failed", ex);
                fishmod.utils.debug.FishDebug.LOGGER.warn("[ProfileStats] error: {}", ex.toString());
                cb.onData(-1, -1);
            }
        }, API_EXECUTOR);
    }

    public static class WormStats {
        public int     worm    = 0;
        public int     scatha  = 0;
        public long    total   = 0;
        public int     tier    = 0;
        public int     maxTier = 0;
        public Integer nextTierKills;
        public boolean found   = false;
    }

    private static final int[] WORM_BESTIARY_BRACKET =
        {1, 2, 3, 5, 7, 10, 15, 20, 25, 30, 60, 120, 200, 300, 400};

    private static WormStats computeWormStats(int worm, int scatha) {
        WormStats s = new WormStats();
        s.worm    = worm;
        s.scatha  = scatha;
        s.total   = (long) worm + scatha;
        s.maxTier = WORM_BESTIARY_BRACKET.length;
        int tier = s.maxTier;
        Integer next = null;
        for (int i = 0; i < WORM_BESTIARY_BRACKET.length; i++) {
            if (s.total < WORM_BESTIARY_BRACKET[i]) { tier = i; next = WORM_BESTIARY_BRACKET[i]; break; }
        }
        s.tier = tier;
        s.nextTierKills = next;
        return s;
    }

    public interface WormStatsCallback { void onData(WormStats data); }

    public static void getWormStats(Minecraft mc, String ign, WormStatsCallback rawCb) {
        WormStatsCallback cb = data -> mc.execute(() -> rawCb.onData(data));
        CompletableFuture.runAsync(() -> {
            String uuid = resolveUuidBlocking(ign);
            if (uuid == null) { cb.onData(new WormStats()); return; }
            try {
                HttpRequest req = proxyGet("/skyblock/profiles?uuid=" + uuid, 12);
                HttpResponse<String> r = HTTP.send(req, HttpResponse.BodyHandlers.ofString());
                JsonObject root = JsonParser.parseString(r.body()).getAsJsonObject();
                int worm = 0, scatha = 0; boolean found = false;
                if (root.has("profiles") && !root.get("profiles").isJsonNull()) {
                    JsonObject chosen = findSelectedProfile(root);
                    if (chosen != null) {
                        JsonObject member = chosen.getAsJsonObject("members").getAsJsonObject(uuid);
                        if (member.has("bestiary") && member.get("bestiary").isJsonObject()) {
                            JsonObject best = member.getAsJsonObject("bestiary");
                            if (best.has("kills") && best.get("kills").isJsonObject()) {
                                found = true;
                                for (Map.Entry<String, JsonElement> e : best.getAsJsonObject("kills").entrySet()) {
                                    int v;
                                    try { v = e.getValue().getAsInt(); } catch (Exception ex) { continue; }
                                    String k = e.getKey();
                                    if (SCATHA_PAT.matcher(k).matches())    scatha += v;
                                    else if (WORM_PAT.matcher(k).matches()) worm   += v;
                                }
                            }
                        }
                    }
                }
                WormStats s = computeWormStats(worm, scatha);
                s.found = found;
                cb.onData(s);
            } catch (Exception ex) { fishmod.utils.debug.FishDiag.fail("HypixelApi.130", "getWormStats failed", ex);
                fishmod.utils.debug.FishDebug.LOGGER.warn("[WormStats] error: {}", ex.toString());
                cb.onData(new WormStats());
            }
        }, API_EXECUTOR);
    }

    public interface StorageLayoutCallback {
        void onLayout(Map<Integer, Integer> rows, String error);
    }

    public static void getStorageLayout(Minecraft mc, StorageLayoutCallback cb) {
        getLocalMember(mc, member -> {
            if (member == null || !member.has("inventory")) {
                cb.onLayout(null, "No profile data — is the inventory API enabled on your profile?");
                return;
            }
            CompletableFuture.runAsync(() -> {
                try {
                    JsonObject inv = member.getAsJsonObject("inventory");
                    Map<Integer, Integer> rows = new HashMap<>();

                    int ecCount = slotListSize(inv.has("ender_chest_contents") ? inv.getAsJsonObject("ender_chest_contents") : null);
                    for (int p = 0; p * 45 < ecCount && p < 9; p++) {
                        int pageItems = Math.min(ecCount, (p + 1) * 45) - p * 45;
                        rows.put(p, Math.max(1, Math.min(5, (pageItems + 8) / 9)));
                    }

                    if (inv.has("backpack_contents") && inv.get("backpack_contents").isJsonObject()) {
                        for (Map.Entry<String, JsonElement> e : inv.getAsJsonObject("backpack_contents").entrySet()) {
                            int slot;
                            try { slot = Integer.parseInt(e.getKey()); } catch (NumberFormatException ex) { continue; }
                            if (slot < 0 || slot > 17 || !e.getValue().isJsonObject()) continue;
                            int size = slotListSize(e.getValue().getAsJsonObject());
                            if (size > 0) rows.put(slot + 9, Math.max(1, Math.min(6, (size + 8) / 9)));
                        }
                    }

                    cb.onLayout(rows, rows.isEmpty() ? "No storage pages found on this profile." : null);
                } catch (Exception ex) { fishmod.utils.debug.FishDiag.fail("HypixelApi.131", "getStorageLayout failed", ex);
                    cb.onLayout(null, "parse error: " + ex.getMessage());
                }
            });
        });
    }

    private static int slotListSize(JsonObject slot) {
        try {
            if (slot == null || !slot.has("data")) return 0;
            String b64 = slot.get("data").getAsString();
            if (b64.isEmpty()) return 0;
            byte[] bytes = java.util.Base64.getDecoder().decode(b64);
            CompoundTag root = NbtIo.readCompressed(new ByteArrayInputStream(bytes), NbtAccounter.unlimitedHeap());
            ListTag items = root.getList("i").orElse(null);
            return items == null ? 0 : items.size();
        } catch (Exception e) { fishmod.utils.debug.FishDiag.fail("HypixelApi.132", "slotListSize failed", e);
            return 0;
        }
    }

    public static void getMemberByName(String ign, java.util.function.Consumer<JsonObject> cb) {
        CompletableFuture.runAsync(() -> {
            String uuid = resolveUuidBlocking(ign);
            if (uuid == null) { cb.accept(null); return; }
            try {
                HttpRequest req = proxyGet("/skyblock/profiles?uuid=" + uuid, 12);
                HttpResponse<String> r = HTTP.send(req, HttpResponse.BodyHandlers.ofString());
                cb.accept(findSelectedMember(JsonParser.parseString(r.body()).getAsJsonObject(), uuid));
            } catch (Exception ex) { fishmod.utils.debug.FishDiag.fail("HypixelApi.R1", "getMemberByName failed", ex); cb.accept(null); }
        }, API_EXECUTOR);
    }
}
