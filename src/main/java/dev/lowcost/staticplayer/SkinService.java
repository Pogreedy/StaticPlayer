package dev.lowcost.staticplayer;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.authlib.GameProfile;
import com.mojang.authlib.properties.Property;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import javax.annotation.Nullable;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.server.MinecraftServer;

/** Asynchronous Mojang texture resolver with a signed-property disk cache. */
public final class SkinService {

    private static final long MAX_CACHE_AGE_MS = 7L * 24L * 60L * 60L * 1000L;
    private static final Gson GSON = new Gson();
    private final Map<String, SkinData> memory = new ConcurrentHashMap<>();
    private final Map<String, CompletableFuture<SkinData>> pending = new ConcurrentHashMap<>();
    private ExecutorService executor;
    private File cacheDirectory;

    public void initialize(File configDirectory) {
        cacheDirectory = new File(configDirectory, "staticplayer/skins");
        executor = Executors.newFixedThreadPool(2, runnable -> {
            Thread thread = new Thread(runnable, "StaticPlayer-SkinLoader");
            thread.setDaemon(true);
            return thread;
        });
    }

    public void shutdown() {
        if (executor != null) executor.shutdownNow();
        pending.clear();
        memory.clear();
    }

    public void applyAutomatic(MinecraftServer server, StaticPlayer target) {
        applyPlayerSkin(server, target, target.getName(), false, null);
    }

    public void applyPlayerSkin(MinecraftServer server, StaticPlayer target, String sourceName, boolean forceRefresh,
        @Nullable ResultListener listener) {
        EntityPlayerMP online = server.getPlayerList().getPlayerByUsername(sourceName);
        Property onlineTexture = online == null ? null : firstTexture(online.getGameProfile());
        if (onlineTexture != null) {
            SkinData skin = SkinData.from(sourceName, onlineTexture);
            memory.put(sourceName.toLowerCase(Locale.ROOT), skin);
            apply(server, target, skin);
            if (skin.signature != null) executor.execute(() -> writeCache(sourceName, skin));
            notify(listener, true, "Loaded skin from online player " + sourceName);
            return;
        }

        String key = sourceName.toLowerCase(Locale.ROOT);
        SkinData remembered = forceRefresh ? null : memory.get(key);
        if (remembered != null) {
            apply(server, target, remembered);
            notify(listener, true, "Loaded skin from memory cache: " + sourceName);
            return;
        }

        CompletableFuture<SkinData> future = pending.computeIfAbsent(key,
            ignored -> CompletableFuture.supplyAsync(() -> load(sourceName, forceRefresh), executor));
        future.whenComplete((skin, error) -> server.addScheduledTask(() -> {
            pending.remove(key, future);
            if (target.isDead || StaticPlayerMod.PLAYERS.get(target.getName()) != target) return;
            if (error != null || skin == null) {
                String message = error == null ? "Skin not found: " + sourceName
                    : "Skin load failed for " + sourceName + ": " + rootMessage(error);
                notify(listener, false, message);
                return;
            }
            memory.put(key, skin);
            apply(server, target, skin);
            notify(listener, true, "Applied skin of " + sourceName + " to " + target.getName());
        }));
    }

    public void reset(MinecraftServer server, StaticPlayer target) {
        target.getGameProfile().getProperties().removeAll("textures");
        refreshTracking(target);
    }

    private SkinData load(String name, boolean forceRefresh) {
        SkinData cached = readCache(name);
        if (!forceRefresh && cached != null && System.currentTimeMillis() - cached.cachedAt <= MAX_CACHE_AGE_MS)
            return cached;
        try {
            SkinData downloaded = download(name);
            writeCache(name, downloaded);
            return downloaded;
        } catch (RuntimeException e) {
            if (cached != null) return cached; // Stale signed data is better than a default skin while offline.
            throw e;
        }
    }

    private static SkinData download(String name) {
        JsonObject profile = requestJson("https://api.mojang.com/users/profiles/minecraft/" + urlName(name));
        if (profile == null || !profile.has("id")) throw new IllegalStateException("Mojang profile does not exist");
        String id = profile.get("id").getAsString();
        JsonObject session = requestJson(
            "https://sessionserver.mojang.com/session/minecraft/profile/" + id + "?unsigned=false");
        JsonArray properties = session == null ? null : session.getAsJsonArray("properties");
        if (properties != null) {
            for (int i = 0; i < properties.size(); i++) {
                JsonObject property = properties.get(i).getAsJsonObject();
                if ("textures".equals(property.get("name").getAsString()) && property.has("signature")) {
                    return new SkinData(name, property.get("value").getAsString(),
                        property.get("signature").getAsString(), System.currentTimeMillis());
                }
            }
        }
        throw new IllegalStateException("Mojang returned no signed texture property");
    }

    @Nullable
    private SkinData readCache(String name) {
        File file = cacheFile(name);
        if (!file.isFile()) return null;
        try (BufferedReader reader = new BufferedReader(new FileReader(file))) {
            SkinData data = GSON.fromJson(reader, SkinData.class);
            return data != null && data.value != null && data.signature != null ? data : null;
        } catch (Exception ignored) {
            return null;
        }
    }

    private void writeCache(String name, SkinData data) {
        try {
            if (!cacheDirectory.isDirectory() && !cacheDirectory.mkdirs()) return;
            File target = cacheFile(name);
            File temporary = new File(cacheDirectory, target.getName() + ".tmp");
            try (FileWriter writer = new FileWriter(temporary)) {
                GSON.toJson(data, writer);
            }
            Files.move(temporary.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
        } catch (Exception ignored) {
            // Cache write failure must never fail an otherwise valid skin request.
        }
    }

    private File cacheFile(String name) {
        return new File(cacheDirectory, name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_]", "_") + ".json");
    }

    private static JsonObject requestJson(String address) {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(address).openConnection();
            connection.setConnectTimeout(5000);
            connection.setReadTimeout(5000);
            connection.setRequestProperty("Accept", "application/json");
            connection.setRequestProperty("User-Agent", "StaticPlayer/1.0");
            int status = connection.getResponseCode();
            if (status == 204 || status == 404) return null;
            if (status != 200) throw new IllegalStateException("HTTP " + status);
            try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(connection.getInputStream(), StandardCharsets.UTF_8))) {
                return GSON.fromJson(reader, JsonObject.class);
            }
        } catch (Exception e) {
            throw new IllegalStateException(e.getMessage(), e);
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    private static void apply(MinecraftServer server, StaticPlayer target, SkinData skin) {
        target.getGameProfile().getProperties().removeAll("textures");
        target.getGameProfile().getProperties().put("textures", new Property("textures", skin.value, skin.signature));
        refreshTracking(target);
    }

    private static void refreshTracking(StaticPlayer target) {
        // Profile properties are only read when player-info/spawn packets arrive.
        StaticPlayerManager.refreshClientProfile(target);
    }

    @Nullable
    private static Property firstTexture(GameProfile profile) {
        for (Property property : profile.getProperties().get("textures")) return property;
        return null;
    }

    private static SkinData fromProperty(String name, Property property) {
        return new SkinData(name, property.getValue(), property.hasSignature() ? property.getSignature() : null,
            System.currentTimeMillis());
    }

    private static String urlName(String value) {
        try {
            return java.net.URLEncoder.encode(value, "UTF-8");
        } catch (Exception impossible) {
            return value;
        }
    }

    private static String rootMessage(Throwable error) {
        Throwable current = error;
        while (current.getCause() != null) current = current.getCause();
        return current.getMessage() == null ? current.getClass().getSimpleName() : current.getMessage();
    }

    private static void notify(@Nullable ResultListener listener, boolean success, String message) {
        if (listener != null) listener.complete(success, message);
    }

    public interface ResultListener {
        void complete(boolean success, String message);
    }

    private static final class SkinData {
        String playerName;
        String value;
        String signature;
        long cachedAt;

        SkinData(String playerName, String value, String signature, long cachedAt) {
            this.playerName = playerName;
            this.value = value;
            this.signature = signature;
            this.cachedAt = cachedAt;
        }

        static SkinData from(String name, Property property) {
            return fromProperty(name, property);
        }
    }
}
