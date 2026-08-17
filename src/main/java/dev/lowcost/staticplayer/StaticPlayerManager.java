package dev.lowcost.staticplayer;

import com.mojang.authlib.GameProfile;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import javax.annotation.Nullable;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.inventory.EntityEquipmentSlot;
import net.minecraft.server.MinecraftServer;
import net.minecraft.network.play.server.SPacketEntityEquipment;
import net.minecraft.network.play.server.SPacketEntityHeadLook;
import net.minecraft.network.play.server.SPacketEntityMetadata;
import net.minecraft.network.play.server.SPacketPlayerListItem;
import net.minecraft.network.play.server.SPacketSpawnPlayer;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.event.world.WorldEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;

public final class StaticPlayerManager {

    private final Map<String, StaticPlayer> players = new LinkedHashMap<>();

    @Nullable
    public StaticPlayer get(String name) {
        return players.get(key(name));
    }

    public Collection<StaticPlayer> all() {
        return new ArrayList<>(players.values());
    }

    public StaticPlayer spawn(MinecraftServer server, WorldServer world, String name, double x, double y, double z,
        float yaw, float pitch) {
        if (get(name) != null) throw new IllegalArgumentException("该假人已存在");
        if (server.getPlayerList().getPlayerByUsername(name) != null) throw new IllegalArgumentException("同名真人在线");

        UUID id = UUID.nameUUIDFromBytes(("StaticPlayer:" + name).getBytes(StandardCharsets.UTF_8));
        StaticPlayer player = new StaticPlayer(world, new GameProfile(id, name));
        player.setLocationAndAngles(x, y, z, yaw, pitch);
        player.rotationYawHead = yaw;
        player.setHealth(player.getMaxHealth());

        // SPacketSpawnPlayer only contains the UUID. Clients need ADD_PLAYER first to learn
        // the GameProfile (including signed textures) and construct the remote player.
        server.getPlayerList().sendPacketToAllPlayers(
            new SPacketPlayerListItem(SPacketPlayerListItem.Action.ADD_PLAYER, player));
        // WorldServer's entity listener then registers the entity with EntityTracker.
        if (!world.spawnEntity(player)) {
            server.getPlayerList().sendPacketToAllPlayers(
                new SPacketPlayerListItem(SPacketPlayerListItem.Action.REMOVE_PLAYER, player));
            throw new IllegalStateException("实体加入世界失败");
        }
        // A FakePlayer has no NetHandlerPlayServer. Keeping it in World.playerEntities would make
        // EntityTracker treat it as a packet recipient when other entities spawn. The statue must
        // remain a tracked entity, but must never be an observing/server-list player.
        world.playerEntities.remove(player);
        server.getPlayerList().sendPacketToAllPlayers(
            new SPacketPlayerListItem(SPacketPlayerListItem.Action.REMOVE_PLAYER, player));
        players.put(key(name), player);
        return player;
    }

    public boolean remove(String name) {
        StaticPlayer player = players.remove(key(name));
        if (player == null) return false;
        removeFromWorld(player);
        return true;
    }

    private void removeFromWorld(StaticPlayer player) {
        MinecraftServer server = player.getServer();
        if (!player.isDead && player.world instanceof WorldServer) {
            // This invokes WorldServer's entity listener, which untracks the entity and sends destroy packets.
            ((WorldServer) player.world).removeEntityDangerously(player);
        }
        if (server != null) server.getPlayerList().sendPacketToAllPlayers(
            new SPacketPlayerListItem(SPacketPlayerListItem.Action.REMOVE_PLAYER, player));
        player.setDead();
    }

    /** Re-sends the profile and spawn packet so clients discard their cached skin for this entity. */
    public static void refreshClientProfile(StaticPlayer player) {
        MinecraftServer server = player.getServer();
        if (server == null || player.isDead) return;
        player.getServerWorld().getEntityTracker().untrack(player);
        server.getPlayerList().sendPacketToAllPlayers(
            new SPacketPlayerListItem(SPacketPlayerListItem.Action.REMOVE_PLAYER, player));
        player.getServerWorld().getEntityTracker().track(player);
    }

    @SubscribeEvent
    public void onStartTracking(PlayerEvent.StartTracking event) {
        if (!(event.getTarget() instanceof StaticPlayer) || !(event.getEntityPlayer() instanceof EntityPlayerMP)) return;
        StaticPlayer target = (StaticPlayer) event.getTarget();
        EntityPlayerMP viewer = (EntityPlayerMP) event.getEntityPlayer();
        // Forge fires StartTracking after the tracker's first spawn packet. Re-send the player
        // spawn after a temporary profile entry, then remove that entry from Tab immediately.
        viewer.connection.sendPacket(new SPacketPlayerListItem(SPacketPlayerListItem.Action.ADD_PLAYER, target));
        viewer.connection.sendPacket(new SPacketSpawnPlayer(target));
        viewer.connection.sendPacket(new SPacketEntityMetadata(target.getEntityId(), target.getDataManager(), true));
        for (EntityEquipmentSlot slot : EntityEquipmentSlot.values()) {
            if (!target.getItemStackFromSlot(slot).isEmpty())
                viewer.connection.sendPacket(new SPacketEntityEquipment(target.getEntityId(), slot,
                    target.getItemStackFromSlot(slot)));
        }
        viewer.connection.sendPacket(
            new SPacketEntityHeadLook(target, (byte) (target.rotationYawHead * 256.0F / 360.0F)));
        viewer.connection.sendPacket(new SPacketPlayerListItem(SPacketPlayerListItem.Action.REMOVE_PLAYER, target));
    }

    public void clear() {
        for (StaticPlayer player : new ArrayList<>(players.values())) removeFromWorld(player);
        players.clear();
    }

    @SubscribeEvent
    public void onWorldUnload(WorldEvent.Unload event) {
        if (event.getWorld().isRemote) return;
        for (StaticPlayer player : new ArrayList<>(players.values())) {
            if (player.world == event.getWorld()) {
                players.remove(key(player.getName()));
                removeFromWorld(player);
            }
        }
    }

    public static boolean isLoaded(StaticPlayer player, BlockPos pos) {
        return player.getServerWorld().getChunkProvider().getLoadedChunk(pos.getX() >> 4, pos.getZ() >> 4) != null;
    }

    public static boolean isLoaded(StaticPlayer player, Entity entity) {
        return isLoaded(player, new BlockPos(entity.posX, entity.posY, entity.posZ));
    }

    private static String key(String name) {
        return name.toLowerCase(Locale.ROOT);
    }
}
