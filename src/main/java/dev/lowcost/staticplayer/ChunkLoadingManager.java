package dev.lowcost.staticplayer;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.ForgeChunkManager;
import net.minecraftforge.common.ForgeChunkManager.Ticket;
import net.minecraftforge.common.config.Configuration;
import net.minecraftforge.event.world.WorldEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;

/** Global, configurable Forge chunk tickets. No polling or tick handler is used. */
public final class ChunkLoadingManager {

    public static final int DEFAULT_RADIUS = 3;
    public static final int MAX_RADIUS = 3;
    private final StaticPlayerManager players;
    private final Map<String, Entry> entries = new LinkedHashMap<>();
    private Object modInstance;
    private Configuration config;
    private boolean enabled;
    private int radius = DEFAULT_RADIUS;

    public ChunkLoadingManager(StaticPlayerManager players) {
        this.players = players;
    }

    public void initialize(Object modInstance, File configFile) {
        this.modInstance = modInstance;
        config = new Configuration(configFile);
        config.load();
        enabled = config.getBoolean("enabled", "chunk_loading", false,
            "Allow every Static Player to keep surrounding chunks loaded.");
        radius = config.getInt("radius", "chunk_loading", DEFAULT_RADIUS, 0, MAX_RADIUS,
            "Chunk radius around each statue. 0=1x1, 1=3x3, 2=5x5, 3=7x7.");
        if (config.hasChanged()) config.save();

        // Static players are not persistent. Discard tickets left by an interrupted prior run
        // instead of restoring chunks without an owning statue.
        ForgeChunkManager.setForcedChunkLoadingCallback(modInstance,
            (tickets, world) -> tickets.forEach(ForgeChunkManager::releaseTicket));
    }

    public String setEnabled(boolean newEnabled, int newRadius) {
        if (newRadius < 0 || newRadius > MAX_RADIUS)
            throw new IllegalArgumentException("Chunk radius must be between 0 and " + MAX_RADIUS);
        releaseAll();
        enabled = newEnabled;
        radius = newRadius;
        saveConfig();
        if (!enabled) {
            StaticPlayerMod.LOGGER.info("Global static-player chunk loading disabled; all tickets released");
            return "Global static-player chunk loading is OFF; all tickets were released";
        }

        StaticPlayerMod.LOGGER.warn(
            "Global static-player chunk loading ENABLED with radius {} ({} chunks per statue). This can affect TPS.",
            radius, chunkCount(radius));

        int loaded = 0;
        List<String> failures = new ArrayList<>();
        for (StaticPlayer player : players.all()) {
            try {
                enableFor(player);
                loaded++;
            } catch (IllegalArgumentException e) {
                failures.add(player.getName() + ": " + e.getMessage());
            }
        }
        String result = "Global static-player chunk loading is ON: radius " + radius + " ("
            + chunkCount(radius) + " chunks per statue), activated " + loaded + "/" + players.all().size();
        if (!failures.isEmpty()) result += "; failures: " + String.join("; ", failures);
        return result;
    }

    public String status() {
        int tickets = 0;
        int chunks = 0;
        for (Entry entry : entries.values()) {
            tickets += entry.tickets.size();
            chunks += entry.chunks.size();
        }
        return "Global static-player chunk loading is " + (enabled ? "ON" : "OFF") + ": radius " + radius
            + ", active statues " + entries.size() + "/" + players.all().size() + ", Forge tickets " + tickets
            + ", forced chunks " + chunks;
    }

    public int getRadius() {
        return radius;
    }

    public String onPlayerSpawn(StaticPlayer player) {
        if (!enabled) return null;
        enableFor(player);
        return "Global chunk loading attached: radius " + radius + ", " + chunkCount(radius) + " chunks";
    }

    public void onPlayerRemoved(String playerName) {
        release(playerName);
    }

    public void relocate(StaticPlayer player) {
        if (!enabled || !entries.containsKey(key(player.getName()))) return;
        release(player.getName());
        try {
            enableFor(player);
        } catch (IllegalArgumentException e) {
            StaticPlayerMod.LOGGER.error("Unable to relocate chunk tickets for {}: {}", player.getName(), e.getMessage());
        }
    }

    public void clear() {
        releaseAll();
    }

    @SubscribeEvent
    public void onWorldUnload(WorldEvent.Unload event) {
        if (event.getWorld().isRemote) return;
        List<String> remove = new ArrayList<>();
        for (Map.Entry<String, Entry> entry : entries.entrySet()) {
            if (entry.getValue().world == event.getWorld()) {
                releaseEntry(entry.getValue());
                remove.add(entry.getKey());
            }
        }
        for (String key : remove) entries.remove(key);
    }

    private void enableFor(StaticPlayer player) {
        String key = key(player.getName());
        if (entries.containsKey(key)) return;
        WorldServer world = player.getServerWorld();
        Set<ChunkPos> wanted = chunksAround(chunkX(player), chunkZ(player), radius);
        Entry entry = new Entry(world, radius, chunkX(player), chunkZ(player));
        List<ChunkPos> remaining = new ArrayList<>(wanted);
        int cursor = 0;
        try {
            while (cursor < remaining.size()) {
                Ticket ticket = ForgeChunkManager.requestTicket(modInstance, world, ForgeChunkManager.Type.NORMAL);
                if (ticket == null)
                    throw new IllegalArgumentException("Forge denied another ticket; check forgeChunkLoading.cfg limits");
                entry.tickets.add(ticket);
                int capacity = ticket.getMaxChunkListDepth();
                if (capacity <= 0) capacity = remaining.size() - cursor;
                ticket.getModData().setString("StaticPlayer", player.getName());
                ticket.getModData().setInteger("Radius", radius);
                ticket.getModData().setInteger("Part", entry.tickets.size() - 1);
                for (int used = 0; used < capacity && cursor < remaining.size(); used++, cursor++) {
                    ChunkPos chunk = remaining.get(cursor);
                    ForgeChunkManager.forceChunk(ticket, chunk);
                    entry.chunks.add(chunk);
                }
            }
            entries.put(key, entry);
        } catch (RuntimeException e) {
            releaseEntry(entry);
            throw e;
        }
    }

    private void release(String playerName) {
        Entry entry = entries.remove(key(playerName));
        if (entry != null) releaseEntry(entry);
    }

    private void releaseAll() {
        for (Entry entry : new ArrayList<>(entries.values())) releaseEntry(entry);
        entries.clear();
    }

    private static void releaseEntry(Entry entry) {
        for (Ticket ticket : new ArrayList<>(entry.tickets)) ForgeChunkManager.releaseTicket(ticket);
        entry.tickets.clear();
        entry.chunks.clear();
    }

    private void saveConfig() {
        if (config == null) return;
        config.get("chunk_loading", "enabled", false).set(enabled);
        config.get("chunk_loading", "radius", DEFAULT_RADIUS).set(radius);
        config.save();
    }

    private static Set<ChunkPos> chunksAround(int centerX, int centerZ, int radius) {
        Set<ChunkPos> result = new LinkedHashSet<>();
        for (int x = centerX - radius; x <= centerX + radius; x++)
            for (int z = centerZ - radius; z <= centerZ + radius; z++) result.add(new ChunkPos(x, z));
        return result;
    }

    private static int chunkX(StaticPlayer player) {
        return ((int) Math.floor(player.posX)) >> 4;
    }

    private static int chunkZ(StaticPlayer player) {
        return ((int) Math.floor(player.posZ)) >> 4;
    }

    private static int chunkCount(int radius) {
        int diameter = radius * 2 + 1;
        return diameter * diameter;
    }

    private static String key(String name) {
        return name.toLowerCase(Locale.ROOT);
    }

    private static final class Entry {
        final World world;
        final int radius;
        final int centerX;
        final int centerZ;
        final List<Ticket> tickets = new ArrayList<>();
        final Set<ChunkPos> chunks = new LinkedHashSet<>();

        Entry(World world, int radius, int centerX, int centerZ) {
            this.world = world;
            this.radius = radius;
            this.centerX = centerX;
            this.centerZ = centerZ;
        }
    }
}
