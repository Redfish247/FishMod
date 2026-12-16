package fishmod.utils;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import fishmod.utils.debug.FishDebug;
import fishmod.utils.debug.FishDiag;
import net.minecraft.client.Minecraft;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.regex.Pattern;

public final class FishProxy {
    public static final String BASE = "https://fishmod.dev";
    public static final String TOKEN = "fishmod123";
    private static final long AUTH_RETRY_MS = 10 * 60 * 1000L;
    private static final long AUTH_REFRESH_MS = 10 * 60 * 1000L;
    private static final Pattern VS_PAT = Pattern.compile("[\\uFE00-\\uFE0F\\u200D]");

    private static volatile String authToken;
    private static volatile String authFor;
    private static volatile long authExp;
    private static volatile long authRetryAt;
    private static CompletableFuture<String> authing;

    private FishProxy() {}

    public static String caller() {
        var p = Minecraft.getInstance().player;
        return p != null ? p.getUUID().toString().replace("-", "") : "";
    }

    private static String account() {
        return Minecraft.getInstance().getUser().getProfileId().toString().replace("-", "");
    }

    public static String currentAuth() {
        String t = authToken;
        if (t == null || System.currentTimeMillis() >= authExp) return null;
        try { return account().equals(authFor) ? t : null; } catch (Exception e) { return null; }
    }

    public static void eachHeader(BiConsumer<String, String> put) {
        put.accept("X-FishMod-Token", TOKEN);
        put.accept("X-FishMod-Caller", caller());
        String t = currentAuth();
        if (t != null) put.accept("X-FishMod-Auth", t);
    }

    public static HttpRequest.Builder headers(HttpRequest.Builder b) {
        eachHeader(b::header);
        return b.header("User-Agent", "Mozilla/5.0");
    }

    public static HttpRequest.Builder request(String path, int timeoutSec) {
        return headers(HttpRequest.newBuilder(URI.create(BASE + path)).timeout(Duration.ofSeconds(timeoutSec)));
    }

    private static HttpRequest get(String path, int timeoutSec) {
        return request(path, timeoutSec).GET().build();
    }

    public static synchronized CompletableFuture<String> auth() {
        String t = currentAuth();
        long now = System.currentTimeMillis();
        if (t != null && now < authExp - AUTH_REFRESH_MS) return CompletableFuture.completedFuture(t);
        if (authing != null && !authing.isDone()) return authing;
        if (now < authRetryAt) return CompletableFuture.completedFuture(t);
        authing = CompletableFuture.supplyAsync(FishProxy::login).exceptionally(e -> {
            authRetryAt = System.currentTimeMillis() + AUTH_RETRY_MS;
            FishDebug.LOGGER.warn("[FishProxy] login failed, sending without proof: {}", e.toString());
            return currentAuth();
        });
        return authing;
    }

    private static String login() {
        try {
            Minecraft mc = Minecraft.getInstance();
            var user = mc.getUser();
            String me = user.getProfileId().toString().replace("-", "");
            JsonObject body = new JsonObject();
            body.addProperty("name", user.getName());
            JsonObject challenge = postJson("/auth/challenge", body);
            var keys = mc.getProfileKeyPairManager().prepareKeyPair().get(20, TimeUnit.SECONDS).orElseThrow(() -> new IOException("no Mojang chat key"));
            var pub = keys.publicKey().data();
            var signer = java.security.Signature.getInstance("SHA256withRSA");
            signer.initSign(keys.privateKey());
            signer.update(challenge.get("serverId").getAsString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            var b64 = java.util.Base64.getEncoder();
            body.addProperty("ts", challenge.get("ts").getAsLong());
            body.addProperty("uuid", me);
            body.addProperty("keyExp", pub.expiresAt().toEpochMilli());
            body.addProperty("key", b64.encodeToString(pub.key().getEncoded()));
            body.addProperty("keySig", b64.encodeToString(pub.keySignature()));
            body.addProperty("sig", b64.encodeToString(signer.sign()));
            JsonObject res = postJson("/auth/verify", body);
            if (!me.equals(res.get("uuid").getAsString())) throw new IOException("login returned another uuid");
            authFor = me;
            authExp = res.get("exp").getAsLong();
            authToken = res.get("token").getAsString();
            return authToken;
        } catch (Exception e) {
            throw new CompletionException(e);
        }
    }

    private static JsonObject postJson(String path, JsonObject body) throws IOException, InterruptedException {
        HttpRequest req = HttpRequest.newBuilder(URI.create(BASE + path)).timeout(Duration.ofSeconds(10))
            .header("X-FishMod-Token", TOKEN).header("Content-Type", "application/json").header("User-Agent", "Mozilla/5.0")
            .POST(HttpRequest.BodyPublishers.ofString(body.toString())).build();
        HttpResponse<String> r = Http.CLIENT.send(req, HttpResponse.BodyHandlers.ofString());
        JsonElement el = r.statusCode() == 200 ? JsonParser.parseString(r.body()) : null;
        if (el == null || !el.isJsonObject() || !el.getAsJsonObject().has("success") || !el.getAsJsonObject().get("success").getAsBoolean())
            throw new IOException(path + " HTTP " + r.statusCode());
        return el.getAsJsonObject();
    }

    public static CompletableFuture<HttpResponse<String>> postAuthed(String path, JsonObject body, int timeoutSec) {
        return sendAuthed("POST", path, body, timeoutSec);
    }

    public static CompletableFuture<HttpResponse<String>> sendAuthed(String method, String path, JsonObject body, int timeoutSec) {
        return auth()
            .thenCompose(t -> Http.sendAsync(request(path, timeoutSec)
                .header("Content-Type", "application/json")
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body.toString())).build(), HttpResponse.BodyHandlers.ofString()))
            .thenApply(r -> { if (r.statusCode() == 401) authToken = null; return r; });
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
            HttpRequest req = request("/seen", 10)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(o.toString()))
                .build();
            Http.sendAsync(req, HttpResponse.BodyHandlers.ofString()).thenAccept(r -> {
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
                } catch (Exception ignored) { FishDiag.fail("HypixelApi.99", "reportSeen failed", ignored); cb.onData(null, null, null, null, null, 0L); }
            }).exceptionally(t -> { FishDiag.fail("HypixelApi.100", "reportSeen request future failed", t); cb.onData(null, null, null, null, null, 0L); return null; });
        } catch (Exception e) { FishDiag.fail("HypixelApi.101", "reportSeen failed", e); cb.onData(null, null, null, null, null, 0L); }
    }

    public static void uploadNick(String uuidNoDashes, String nick) {
        JsonObject o = new JsonObject();
        o.addProperty("uuid", uuidNoDashes);
        o.addProperty("nick", nick == null ? "" : nick);
        postAuthed("/nick", o, 10).exceptionally(t -> { FishDiag.fail("HypixelApi.102", "uploadNick failed", t); return null; });
    }

    public static void fetchNicks(Collection<String> uuidsNoDashes, Consumer<Map<String, String>> cb) {
        fetchNicks(uuidsNoDashes, cb, true);
    }

    private static void fetchNicks(Collection<String> uuidsNoDashes, Consumer<Map<String, String>> cb, boolean mayRetry) {
        if (uuidsNoDashes == null || uuidsNoDashes.isEmpty()) { cb.accept(Map.of()); return; }
        try {
            String q = String.join(",", uuidsNoDashes);
            Http.sendAsync(get("/nicks?uuids=" + q, 10), HttpResponse.BodyHandlers.ofString()).thenAccept(r -> {
                String body = r.body();
                if (r.statusCode() != 200 || body == null || !body.stripLeading().startsWith("{")) {
                    if (mayRetry) {
                        CompletableFuture.delayedExecutor(5, TimeUnit.SECONDS).execute(() -> fetchNicks(uuidsNoDashes, cb, false));
                    } else {
                        FishDebug.LOGGER.debug("[Nicks] bad response: http={}", r.statusCode());
                        cb.accept(Map.of());
                    }
                    return;
                }
                Map<String, String> out = new HashMap<>();
                try {
                    out = parseStringMap(JsonParser.parseString(body).getAsJsonObject(), "nicks");
                } catch (Exception ignored) { FishDiag.fail("HypixelApi.103", "fetchNicks failed", ignored); }
                cb.accept(out);
            }).exceptionally(t -> { FishDiag.fail("HypixelApi.104", "fetchNicks request future failed", t); cb.accept(Map.of()); return null; });
        } catch (Exception e) { FishDiag.fail("HypixelApi.105", "fetchNicks failed", e); cb.accept(Map.of()); }
    }

    public static void uploadItems(String uuidNoDashes, String itemsJson, Runnable onRetry) {
        JsonObject o = new JsonObject();
        o.addProperty("uuid", uuidNoDashes);
        o.addProperty("items", itemsJson == null ? "" : itemsJson);
        postAuthed("/items", o, 10).whenComplete((r, t) -> {
            if (t != null || r.statusCode() >= 500 || r.statusCode() == 429) onRetry.run();
        });
    }

    public static void uploadScale(String uuidNoDashes, float x, float y, float z, String model) {
        JsonObject o = new JsonObject();
        o.addProperty("uuid", uuidNoDashes);
        o.addProperty("scale", x + "," + y + "," + z + (model == null || model.equals("PLAYER") ? "" : "," + model));
        postAuthed("/scale", o, 10).exceptionally(t -> { FishDiag.fail("HypixelApi.106", "uploadScale failed", t); return null; });
    }

    public static CompletableFuture<Boolean> uploadCape(String uuidNoDashes, String pngBase64) {
        JsonObject o = new JsonObject();
        o.addProperty("uuid", uuidNoDashes);
        o.addProperty("png", pngBase64 == null ? "" : pngBase64);
        return postAuthed("/cape", o, 15).thenApply(r -> r.statusCode() == 200).exceptionally(t -> false);
    }

    public static void fetchCape(String hash, Consumer<byte[]> cb) {
        try {
            Http.sendAsync(get("/cape?h=" + hash, 10), HttpResponse.BodyHandlers.ofByteArray()).whenComplete((r, t) -> {
                try {
                    cb.accept(t == null && r != null && r.statusCode() == 200 ? r.body() : null);
                } catch (Exception e) { FishDiag.fail("HypixelApi.cape2", "fetchCape callback failed", e); }
            });
        } catch (Exception e) { FishDiag.fail("HypixelApi.cape3", "fetchCape failed", e); cb.accept(null); }
    }

    public interface SyncCallback {
        void onData(long version, Map<String, String> nicks, Map<String, String> items, Map<String, String> scales, Map<String, String> badges, Set<String> blocked, Map<String, Long> cleared, Map<String, String> capes);
    }

    public static void fetchSync(Collection<String> uuidsNoDashes, long version, SyncCallback cb) {
        if (uuidsNoDashes == null || uuidsNoDashes.isEmpty()) { cb.onData(version, null, null, null, null, null, null, null); return; }
        try {
            String q = String.join(",", uuidsNoDashes);
            Http.sendAsync(get("/sync?since=" + version + "&uuids=" + q, 10), HttpResponse.BodyHandlers.ofString()).thenAccept(r -> {
                try {
                    String body = r.body();
                    JsonElement el = body == null || body.isBlank() ? null : JsonParser.parseString(body);
                    if (el == null || !el.isJsonObject()) { cb.onData(version, null, null, null, null, null, null, null); return; }
                    JsonObject root = el.getAsJsonObject();
                    if (!root.has("success") || !root.get("success").getAsBoolean()) { cb.onData(version, null, null, null, null, null, null, null); return; }
                    long ver = root.has("version") ? root.get("version").getAsLong() : version;
                    if (!root.has("changed") || !root.get("changed").getAsBoolean()) { cb.onData(ver, null, null, null, null, null, null, null); return; }
                    cb.onData(ver, parseStringMap(root, "nicks"), parseStringMap(root, "items"), parseStringMap(root, "scales"), parseStringMap(root, "badges"), parseStringSet(root, "blocked"), parseLongMap(root, "cleared"), parseStringMap(root, "capes"));
                } catch (Exception ignored) { FishDiag.fail("HypixelApi.107", "fetchSync failed", ignored); cb.onData(version, null, null, null, null, null, null, null); }
            }).exceptionally(t -> { FishDiag.fail("HypixelApi.108", "fetchSync request future failed", t); cb.onData(version, null, null, null, null, null, null, null); return null; });
        } catch (Exception e) { FishDiag.fail("HypixelApi.109", "fetchSync failed", e); cb.onData(version, null, null, null, null, null, null, null); }
    }

    public static void fetchBadgeDefs(Consumer<List<fishmod.cosmetic.badge.BadgeDef>> cb) {
        try {
            Http.sendAsync(get("/badge-defs", 10), HttpResponse.BodyHandlers.ofString()).thenAccept(r -> {
                List<fishmod.cosmetic.badge.BadgeDef> out = new ArrayList<>();
                if (r.statusCode() < 200 || r.statusCode() >= 300) { cb.accept(out); return; }
                try {
                    JsonObject root = JsonParser.parseString(r.body()).getAsJsonObject();
                    if (root.has("success") && root.get("success").getAsBoolean() && root.has("badges")) {
                        for (var el : root.getAsJsonArray("badges")) {
                            JsonObject o = el.getAsJsonObject();
                            String color = o.has("color") ? o.get("color").getAsString() : "#FFFFFF";
                            int rgb;
                            try { rgb = Integer.parseInt(color.replace("#", ""), 16); } catch (Exception e) { FishDiag.fail("HypixelApi.133", "fetchBadgeDefs failed", e); rgb = 0xFFFFFF; }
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
                    } else {
                        FishDiag.fail("HypixelApi.114", "fetchBadgeDefs response has no badges");
                    }
                } catch (Exception ignored) { FishDiag.fail("HypixelApi.111", "fetchBadgeDefs failed", ignored); }
                cb.accept(out);
            }).exceptionally(t -> { FishDiag.fail("HypixelApi.112", "fetchBadgeDefs request future failed", t); cb.accept(List.of()); return null; });
        } catch (Exception e) { FishDiag.fail("HypixelApi.113", "fetchBadgeDefs failed", e); cb.accept(List.of()); }
    }

    private static Set<String> parseStringSet(JsonObject root, String key) {
        Set<String> out = new HashSet<>();
        if (root.has(key) && root.get(key).isJsonArray()) for (var el : root.getAsJsonArray(key)) out.add(el.getAsString());
        return out;
    }

    private static Map<String, Long> parseLongMap(JsonObject root, String key) {
        Map<String, Long> out = new HashMap<>();
        if (root.has(key) && root.get(key).isJsonObject())
            for (var e : root.getAsJsonObject(key).entrySet()) out.put(e.getKey(), e.getValue().getAsLong());
        return out;
    }

    private static Map<String, String> parseStringMap(JsonObject root, String key) {
        Map<String, String> out = new HashMap<>();
        if (root.has(key) && root.get(key).isJsonObject())
            for (var e : root.getAsJsonObject(key).entrySet())
                if (e.getValue() != null && !e.getValue().isJsonNull())
                    out.put(e.getKey(), e.getValue().getAsString());
        return out;
    }
}
