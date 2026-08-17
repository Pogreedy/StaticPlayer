package dev.lowcost.staticplayer;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.HashSet;
import java.util.Set;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.item.ItemBlock;
import net.minecraft.item.ItemStack;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.WorldServer;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;

/** Low-frequency, bounded command tasks. This is a scheduler, not entity AI. */
public final class AutomationManager {

    public static final int INTERVAL_TICKS = 5;
    public static final int MAX_POSITIONS = 4096;
    public static final int MAX_DISTANCE = 64;
    public static final int MAX_CONCURRENT_TASKS = 32;
    private static final int MAX_INSPECTIONS_PER_RUN = 32;

    private final StaticPlayerManager players;
    private final Map<String, Task> tasks = new LinkedHashMap<>();
    private final Set<String> pickupEnabled = new HashSet<>();
    private int ticks;

    public AutomationManager(StaticPlayerManager players) {
        this.players = players;
    }

    public String startMine(StaticPlayer player, BlockPos first, BlockPos second) {
        return start(player, TaskType.MINE, first, second);
    }

    public String startBuild(StaticPlayer player, BlockPos first, BlockPos second) {
        return start(player, TaskType.BUILD, first, second);
    }

    private String start(StaticPlayer player, TaskType type, BlockPos first, BlockPos second) {
        String key = key(player.getName());
        Task previous = tasks.get(key);
        if (previous != null && previous.state != TaskState.COMPLETE)
            throw new IllegalArgumentException("This static player already has a task; stop it first");
        if (activeTaskCount() >= MAX_CONCURRENT_TASKS)
            throw new IllegalArgumentException("Server limit reached: " + MAX_CONCURRENT_TASKS + " active tasks");

        int minX = Math.min(first.getX(), second.getX());
        int minY = Math.min(first.getY(), second.getY());
        int minZ = Math.min(first.getZ(), second.getZ());
        int maxX = Math.max(first.getX(), second.getX());
        int maxY = Math.max(first.getY(), second.getY());
        int maxZ = Math.max(first.getZ(), second.getZ());
        long sizeX = (long) maxX - minX + 1L;
        long sizeY = (long) maxY - minY + 1L;
        long sizeZ = (long) maxZ - minZ + 1L;
        long volume = sizeX * sizeY * sizeZ;
        if (sizeX > MAX_POSITIONS || sizeY > MAX_POSITIONS || sizeZ > MAX_POSITIONS || volume <= 0L)
            throw new IllegalArgumentException("Task coordinate range is invalid or too large");
        if (volume > MAX_POSITIONS)
            throw new IllegalArgumentException("Task is too large: " + volume + " blocks; maximum is " + MAX_POSITIONS);

        List<BlockPos> positions = new ArrayList<>((int) volume);
        WorldServer world = player.getServerWorld();
        double maxDistanceSq = (double) MAX_DISTANCE * MAX_DISTANCE;
        for (long y = minY; y <= maxY; y++) {
            for (long x = minX; x <= maxX; x++) {
                for (long z = minZ; z <= maxZ; z++) {
                    BlockPos pos = new BlockPos((int) x, (int) y, (int) z);
                    if (pos.distanceSq(player.posX, player.posY, player.posZ) > maxDistanceSq)
                        throw new IllegalArgumentException("Every target must be within " + MAX_DISTANCE + " blocks of the statue");
                    if (!StaticPlayerManager.isLoaded(player, pos))
                        throw new IllegalArgumentException("Task includes an unloaded chunk at " + coordinates(pos));
                    positions.add(pos);
                }
            }
        }
        if (type == TaskType.BUILD) positions.sort(Comparator.comparingInt(BlockPos::getY));
        Task task = new Task(player.getName(), player.dimension, type, positions);
        tasks.put(key, task);
        return type.label + " task queued: " + volume + " positions, one action every " + INTERVAL_TICKS + " ticks";
    }

    public String control(String playerName, String action) {
        Task task = tasks.get(key(playerName));
        if (task == null) return "No automation task for " + playerName;
        if ("status".equals(action)) return task.describe();
        if ("pause".equals(action)) {
            if (task.state == TaskState.COMPLETE) return task.describe();
            task.state = TaskState.PAUSED;
            task.reason = "paused by command";
            return task.describe();
        }
        if ("resume".equals(action)) {
            if (task.state == TaskState.COMPLETE) return task.describe();
            task.state = TaskState.RUNNING;
            task.reason = "resumed by command";
            return task.describe();
        }
        if ("stop".equals(action)) {
            tasks.remove(key(playerName));
            return "Stopped automation task for " + playerName;
        }
        throw new IllegalArgumentException("Expected status, pause, resume or stop");
    }

    public String pickup(StaticPlayer player, String action) {
        String key = key(player.getName());
        if ("status".equals(action))
            return "Automatic pickup for " + player.getName() + " is " + (pickupEnabled.contains(key) ? "ON" : "OFF");
        if ("on".equals(action) || "true".equals(action)) {
            if (!pickupEnabled.contains(key) && pickupEnabled.size() >= MAX_CONCURRENT_TASKS)
                throw new IllegalArgumentException("Server limit reached: " + MAX_CONCURRENT_TASKS + " pickup statues");
            pickupEnabled.add(key);
            return "Automatic pickup enabled for " + player.getName() + " (2-block radius, every " + INTERVAL_TICKS
                + " ticks)";
        }
        if ("off".equals(action) || "false".equals(action)) {
            pickupEnabled.remove(key);
            return "Automatic pickup disabled for " + player.getName();
        }
        throw new IllegalArgumentException("Expected on, off or status");
    }

    public void cancel(String playerName) {
        tasks.remove(key(playerName));
        pickupEnabled.remove(key(playerName));
    }

    public void clear() {
        tasks.clear();
        pickupEnabled.clear();
        ticks = 0;
    }

    @SubscribeEvent
    public void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || ++ticks % INTERVAL_TICKS != 0) return;
        for (Task task : new ArrayList<>(tasks.values())) runOne(task);
        for (String name : new ArrayList<>(pickupEnabled)) pickupNearby(name);
    }

    private void pickupNearby(String name) {
        StaticPlayer player = players.get(name);
        if (player == null || player.isDead) {
            pickupEnabled.remove(name);
            return;
        }
        int minChunkX = MathHelper.floor((player.posX - 2.0D) / 16.0D);
        int maxChunkX = MathHelper.floor((player.posX + 2.0D) / 16.0D);
        int minChunkZ = MathHelper.floor((player.posZ - 2.0D) / 16.0D);
        int maxChunkZ = MathHelper.floor((player.posZ + 2.0D) / 16.0D);
        for (int chunkX = minChunkX; chunkX <= maxChunkX; chunkX++)
            for (int chunkZ = minChunkZ; chunkZ <= maxChunkZ; chunkZ++)
                if (player.getServerWorld().getChunkProvider().getLoadedChunk(chunkX, chunkZ) == null) return;

        AxisAlignedBB area = new AxisAlignedBB(player.posX - 2.0D, player.posY - 1.0D, player.posZ - 2.0D,
            player.posX + 2.0D, player.posY + 2.5D, player.posZ + 2.0D);
        List<EntityItem> items = player.getServerWorld().getEntitiesWithinAABB(EntityItem.class, area);
        int processed = 0;
        for (EntityItem item : items) {
            if (processed++ >= 16) break;
            if (!item.isDead) item.onCollideWithPlayer(player);
        }
    }

    private void runOne(Task task) {
        if (task.state == TaskState.PAUSED || task.state == TaskState.BLOCKED || task.state == TaskState.COMPLETE) return;
        StaticPlayer player = players.get(task.playerName);
        if (player == null || player.isDead || player.dimension != task.dimension) {
            cancel(task.playerName);
            return;
        }
        WorldServer world = player.getServerWorld();
        for (int inspected = 0; inspected < MAX_INSPECTIONS_PER_RUN && task.index < task.positions.size(); inspected++) {
            BlockPos target = task.positions.get(task.index);
            if (!StaticPlayerManager.isLoaded(player, target)) {
                task.state = TaskState.WAITING_CHUNK;
                task.reason = "waiting for loaded chunk at " + coordinates(target);
                return;
            }
            task.state = TaskState.RUNNING;
            if (task.type == TaskType.MINE) {
                IBlockState state = world.getBlockState(target);
                task.index++;
                if (state.getBlock().isAir(state, world, target)) {
                    task.skipped++;
                    continue;
                }
                if (state.getBlockHardness(world, target) < 0.0F || !player.interactionManager.tryHarvestBlock(target)) {
                    task.skipped++;
                    continue;
                }
                player.swingArm(EnumHand.MAIN_HAND);
                task.actions++;
                task.reason = "last mined " + coordinates(target);
                return;
            }
            if (buildOne(task, player, world, target)) return;
            if (task.state == TaskState.BLOCKED) return;
        }
        if (task.index >= task.positions.size()) {
            task.state = TaskState.COMPLETE;
            task.reason = "all positions processed";
        }
    }

    private boolean buildOne(Task task, StaticPlayer player, WorldServer world, BlockPos target) {
        IBlockState current = world.getBlockState(target);
        if (!current.getBlock().isReplaceable(world, target)) {
            task.index++;
            task.skipped++;
            return false;
        }
        EnumHand hand = player.getHeldItemMainhand().getItem() instanceof ItemBlock ? EnumHand.MAIN_HAND
            : player.getHeldItemOffhand().getItem() instanceof ItemBlock ? EnumHand.OFF_HAND : EnumHand.MAIN_HAND;
        ItemStack held = player.getHeldItem(hand);
        if (held.isEmpty() || !(held.getItem() instanceof ItemBlock)) {
            task.state = TaskState.BLOCKED;
            task.reason = "neither hand has a placeable block; give/select blocks, then resume";
            return false;
        }
        EnumFacing face = findSupportFace(player, world, target);
        if (face == null) {
            task.state = TaskState.BLOCKED;
            task.reason = "no loaded solid support beside " + coordinates(target);
            return false;
        }
        BlockPos support = target.offset(face.getOpposite());
        float[] hit = hitForFace(face);
        boolean sneaking = player.isSneaking();
        player.setSneaking(true);
        EnumActionResult result;
        try {
            result = player.interactionManager.processRightClickBlock(player, world, held, hand, support, face, hit[0],
                hit[1], hit[2]);
        } finally {
            player.setSneaking(sneaking);
        }
        if (result != EnumActionResult.SUCCESS || world.getBlockState(target).getBlock().isReplaceable(world, target)) {
            task.state = TaskState.BLOCKED;
            task.reason = "placement was rejected at " + coordinates(target);
            return false;
        }
        task.index++;
        task.actions++;
        task.reason = "last placed " + coordinates(target);
        player.swingArm(hand);
        return true;
    }

    private static EnumFacing findSupportFace(StaticPlayer player, WorldServer world, BlockPos target) {
        EnumFacing[] preferred = { EnumFacing.UP, EnumFacing.NORTH, EnumFacing.SOUTH, EnumFacing.WEST, EnumFacing.EAST,
            EnumFacing.DOWN };
        for (EnumFacing face : preferred) {
            BlockPos support = target.offset(face.getOpposite());
            if (!StaticPlayerManager.isLoaded(player, support)) continue;
            IBlockState state = world.getBlockState(support);
            if (!state.getBlock().isAir(state, world, support) && !state.getBlock().isReplaceable(world, support))
                return face;
        }
        return null;
    }

    private static float[] hitForFace(EnumFacing face) {
        float x = face == EnumFacing.WEST ? 0.0F : face == EnumFacing.EAST ? 1.0F : 0.5F;
        float y = face == EnumFacing.DOWN ? 0.0F : face == EnumFacing.UP ? 1.0F : 0.5F;
        float z = face == EnumFacing.NORTH ? 0.0F : face == EnumFacing.SOUTH ? 1.0F : 0.5F;
        return new float[] { x, y, z };
    }

    private int activeTaskCount() {
        int count = 0;
        for (Task task : tasks.values()) if (task.state != TaskState.COMPLETE) count++;
        return count;
    }

    private static String key(String name) {
        return name.toLowerCase(Locale.ROOT);
    }

    private static String coordinates(BlockPos pos) {
        return pos.getX() + " " + pos.getY() + " " + pos.getZ();
    }

    private enum TaskType {
        MINE("Mining"), BUILD("Building");

        final String label;

        TaskType(String label) {
            this.label = label;
        }
    }

    private enum TaskState {
        RUNNING, PAUSED, WAITING_CHUNK, BLOCKED, COMPLETE
    }

    private static final class Task {
        final String playerName;
        final int dimension;
        final TaskType type;
        final List<BlockPos> positions;
        int index;
        int actions;
        int skipped;
        TaskState state = TaskState.RUNNING;
        String reason = "queued";

        Task(String playerName, int dimension, TaskType type, List<BlockPos> positions) {
            this.playerName = playerName;
            this.dimension = dimension;
            this.type = type;
            this.positions = positions;
        }

        String describe() {
            return type.label + " " + state + ": processed " + index + "/" + positions.size() + ", actions " + actions
                + ", skipped " + skipped + " (" + reason + ")";
        }
    }
}
