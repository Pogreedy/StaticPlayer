package dev.lowcost.staticplayer;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import net.minecraft.command.CommandBase;
import net.minecraft.command.CommandException;
import net.minecraft.command.ICommandSender;
import net.minecraft.command.NumberInvalidException;
import net.minecraft.command.WrongUsageException;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.inventory.EntityEquipmentSlot;
import net.minecraft.item.EnumAction;
import net.minecraft.item.ItemBlock;
import net.minecraft.item.ItemStack;
import net.minecraft.network.play.server.SPacketEntityHeadLook;
import net.minecraft.network.play.server.SPacketEntityMetadata;
import net.minecraft.network.play.server.SPacketEntityTeleport;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.text.TextComponentString;
import net.minecraft.world.WorldServer;
import net.minecraft.world.GameType;

public final class PlayerCommand extends CommandBase {

    private static final String USAGE =
        "/player <spawn|remove|list|attack|break|place|use|slot|offhand|sneak|gamemode|pickup|chunkload|drop|give|inventory|tp|look|skin|mine|build|task> ...";
    private final StaticPlayerManager manager;
    private final SkinService skins;
    private final AutomationManager automation;
    private final ChunkLoadingManager chunkLoading;

    public PlayerCommand(StaticPlayerManager manager, SkinService skins, AutomationManager automation,
        ChunkLoadingManager chunkLoading) {
        this.manager = manager;
        this.skins = skins;
        this.automation = automation;
        this.chunkLoading = chunkLoading;
    }

    @Override
    public String getName() {
        return "player";
    }

    @Override
    public String getUsage(ICommandSender sender) {
        return USAGE;
    }

    @Override
    public int getRequiredPermissionLevel() {
        return 2;
    }

    @Override
    public void execute(MinecraftServer server, ICommandSender sender, String[] args) throws CommandException {
        if (args.length == 0) throw new WrongUsageException(USAGE);
        String action = args[0].toLowerCase(Locale.ROOT);
        if ("spawn".equals(action)) spawn(server, sender, args);
        else if ("remove".equals(action)) remove(sender, args);
        else if ("list".equals(action)) list(sender, args);
        else if ("attack".equals(action)) attack(sender, args);
        else if ("break".equals(action)) breakBlock(sender, args);
        else if ("place".equals(action)) place(sender, args);
        else if ("use".equals(action)) use(sender, args);
        else if ("slot".equals(action)) slot(sender, args);
        else if ("offhand".equals(action)) offhand(sender, args);
        else if ("sneak".equals(action)) sneak(sender, args);
        else if ("gamemode".equals(action) || "gm".equals(action)) gameMode(sender, args);
        else if ("pickup".equals(action)) pickup(sender, args);
        else if ("chunkload".equals(action) || "chunks".equals(action)) chunkLoad(sender, args);
        else if ("drop".equals(action)) drop(sender, args);
        else if ("give".equals(action)) give(sender, args);
        else if ("inventory".equals(action) || "inv".equals(action)) inventory(sender, args);
        else if ("tp".equals(action) || "teleport".equals(action)) teleport(sender, args);
        else if ("look".equals(action)) look(sender, args);
        else if ("skin".equals(action)) skin(server, sender, args);
        else if ("mine".equals(action)) automate(sender, args, true);
        else if ("build".equals(action)) automate(sender, args, false);
        else if ("task".equals(action)) task(sender, args);
        else throw new WrongUsageException(USAGE);
    }

    private void spawn(MinecraftServer server, ICommandSender sender, String[] args) throws CommandException {
        if (args.length != 2 && args.length != 5 && args.length != 7)
            throw new WrongUsageException("/player spawn <name> [x y z [yaw pitch]]");
        validateName(args[1]);
        BlockPos origin = sender.getPosition();
        double x = args.length >= 5 ? parseDouble(origin.getX(), args[2], true) : origin.getX() + 0.5D;
        double y = args.length >= 5 ? parseDouble(origin.getY(), args[3], false) : origin.getY();
        double z = args.length >= 5 ? parseDouble(origin.getZ(), args[4], true) : origin.getZ() + 0.5D;
        float yaw = args.length == 7 ? (float) parseDouble(args[5]) : 0.0F;
        float pitch = args.length == 7 ? (float) parseDouble(args[6], -90.0D, 90.0D) : 0.0F;
        WorldServer world = (WorldServer) sender.getEntityWorld();
        requireLoaded(world, new BlockPos(x, y, z));
        StaticPlayer created;
        try {
            created = manager.spawn(server, world, args[1], x, y, z, yaw, pitch);
        } catch (IllegalArgumentException | IllegalStateException e) {
            throw new CommandException(e.getMessage());
        }
        reply(sender, "Spawned " + args[1]);
        skins.applyAutomatic(server, created);
        try {
            String chunkMessage = chunkLoading.onPlayerSpawn(created);
            if (chunkMessage != null) reply(sender, chunkMessage);
        } catch (IllegalArgumentException e) {
            reply(sender, "Warning: statue spawned but its global chunk ticket failed: " + e.getMessage());
        }
    }

    private void remove(ICommandSender sender, String[] args) throws CommandException {
        requireLength(args, 2, "/player remove <name>");
        automation.cancel(args[1]);
        chunkLoading.onPlayerRemoved(args[1]);
        if (!manager.remove(args[1])) throw new CommandException("Static player not found: " + args[1]);
        reply(sender, "Removed " + args[1]);
    }

    private void list(ICommandSender sender, String[] args) throws CommandException {
        requireLength(args, 1, "/player list");
        List<String> lines = new ArrayList<>();
        for (StaticPlayer player : manager.all()) {
            ItemStack held = player.getHeldItemMainhand();
            String hand = held.isEmpty() ? "empty" : held.getDisplayName() + " x" + held.getCount();
            lines.add(String.format(Locale.ROOT, "%s [dim %d] %.1f %.1f %.1f [hand: %s]", player.getName(),
                player.dimension, player.posX, player.posY, player.posZ, hand));
        }
        reply(sender, lines.isEmpty() ? "No static players" : "Static players (" + lines.size() + "): "
            + String.join("; ", lines));
    }

    private void attack(ICommandSender sender, String[] args) throws CommandException {
        requireLength(args, 3, "/player attack <name> <entityId>");
        StaticPlayer player = player(args[1]);
        int id = parseInt(args[2]);
        Entity target = player.getServerWorld().getEntityByID(id);
        if (target == null || target == player) throw new CommandException("Target entity does not exist");
        requireLoaded(player, new BlockPos(target.posX, target.posY, target.posZ));
        player.attackTargetEntityWithCurrentItem(target);
        player.swingArm(EnumHand.MAIN_HAND);
        reply(sender, "Attacked entity " + id);
    }

    private void breakBlock(ICommandSender sender, String[] args) throws CommandException {
        requireLength(args, 5, "/player break <name> <x> <y> <z>");
        StaticPlayer player = player(args[1]);
        BlockPos target = pos(args, 2);
        requireLoaded(player, target);
        if (!player.interactionManager.tryHarvestBlock(target)) throw new CommandException("Block cannot be broken");
        player.swingArm(EnumHand.MAIN_HAND);
        reply(sender, "Broke block at " + coordinates(target));
    }

    /** Coordinates are the desired destination cell; face selects the supporting side. */
    private void place(ICommandSender sender, String[] args) throws CommandException {
        if (args.length != 5 && args.length != 6 && args.length != 7 && args.length != 9 && args.length != 10)
            throw new WrongUsageException("/player place <name> <x> <y> <z> [face [hitX hitY hitZ]] [main|off]");
        StaticPlayer player = player(args[1]);
        BlockPos destination = pos(args, 2);
        EnumHand hand = args.length == 6 && isHand(args[5]) ? parseHand(args[5])
            : args.length == 7 ? parseHand(args[6]) : args.length == 10 ? parseHand(args[9]) : EnumHand.MAIN_HAND;
        EnumFacing face = args.length >= 6 && !isHand(args[5]) ? parseFace(args[5]) : EnumFacing.UP;
        BlockPos support = destination.offset(face.getOpposite());
        requireLoaded(player, destination);
        requireLoaded(player, support);
        ItemStack held = player.getHeldItem(hand);
        if (held.isEmpty() || !(held.getItem() instanceof ItemBlock))
            throw new CommandException((hand == EnumHand.MAIN_HAND ? "Main hand" : "Offhand")
                + " does not contain a placeable block");
        float[] hit = hit(args, 6);
        EnumActionResult result = player.interactionManager.processRightClickBlock(player, player.getServerWorld(), held,
            hand, support, face, hit[0], hit[1], hit[2]);
        if (result != EnumActionResult.SUCCESS || player.getServerWorld().isAirBlock(destination))
            throw new CommandException("Block placement failed");
        player.swingArm(hand);
        reply(sender, "Placed block at " + coordinates(destination));
    }

    private void use(ICommandSender sender, String[] args) throws CommandException {
        if (args.length >= 3 && args.length <= 5 && "air".equalsIgnoreCase(args[2])) {
            useInAir(sender, args);
            return;
        }
        if (args.length != 5 && args.length != 6 && args.length != 7 && args.length != 9 && args.length != 10)
            throw new WrongUsageException(
                "/player use <name> <x> <y> <z> [face [hitX hitY hitZ]] [main|off], or ... air [ticks] [hand]");
        StaticPlayer player = player(args[1]);
        BlockPos target = pos(args, 2);
        requireLoaded(player, target);
        EnumHand hand = args.length == 6 && isHand(args[5]) ? parseHand(args[5])
            : args.length == 7 ? parseHand(args[6]) : args.length == 10 ? parseHand(args[9]) : EnumHand.MAIN_HAND;
        EnumFacing face = args.length >= 6 && !isHand(args[5]) ? parseFace(args[5]) : EnumFacing.UP;
        float[] hit = hit(args, 6);
        ItemStack held = player.getHeldItem(hand);
        EnumActionResult result;
        if (held.getItem() instanceof ItemBlock) {
            // ItemBlock is temporarily hidden so block activation can happen without overlapping place().
            player.setHeldItem(hand, ItemStack.EMPTY);
            try {
                result = player.interactionManager.processRightClickBlock(player, player.getServerWorld(),
                    ItemStack.EMPTY, hand, target, face, hit[0], hit[1], hit[2]);
            } finally {
                player.setHeldItem(hand, held);
            }
        } else {
            // Non-block items (buckets, hoes, bonemeal, etc.) retain their normal on-block behavior.
            result = player.interactionManager.processRightClickBlock(player, player.getServerWorld(), held, hand,
                target, face, hit[0], hit[1], hit[2]);
        }
        if (result != EnumActionResult.SUCCESS)
            throw new CommandException("Target block is not interactable (use 'place' to place blocks)");
        player.swingArm(hand);
        reply(sender, "Right-clicked block at " + coordinates(target));
    }

    private void useInAir(ICommandSender sender, String[] args) throws CommandException {
        if (args.length == 5 && !isHand(args[4]))
            throw new WrongUsageException("/player use <name> air [durationTicks] [main|off]");
        StaticPlayer player = player(args[1]);
        EnumHand hand = args.length >= 4 && isHand(args[args.length - 1]) ? parseHand(args[args.length - 1])
            : EnumHand.MAIN_HAND;
        ItemStack held = player.getHeldItem(hand);
        if (held.isEmpty()) throw new CommandException((hand == EnumHand.MAIN_HAND ? "Main hand" : "Offhand") + " is empty");
        if (held.getItem() instanceof ItemBlock)
            throw new CommandException("Held item is a block; use /player place instead");
        EnumActionResult result = player.interactionManager.processRightClick(player, player.getServerWorld(), held,
            hand);
        if (result == EnumActionResult.FAIL) throw new CommandException("Item use failed");
        // There is no future tick to finish an active item, so finish it synchronously.
        if (player.isHandActive()) {
            boolean hasDuration = args.length >= 4 && !isHand(args[3]);
            int duration = hasDuration ? parseInt(args[3], 0, held.getMaxItemUseDuration())
                : held.getMaxItemUseDuration();
            EnumAction action = held.getItemUseAction();
            if (action == EnumAction.EAT || action == EnumAction.DRINK) {
                player.setHeldItem(hand, held.onItemUseFinish(player.getServerWorld(), player));
                player.resetActiveHand();
            } else if (action == EnumAction.BOW) {
                held.getItem().onPlayerStoppedUsing(held, player.getServerWorld(), player,
                    held.getMaxItemUseDuration() - duration);
                player.resetActiveHand();
            }
        }
        player.swingArm(hand);
        reply(sender, "Used the main-hand item");
    }

    private void slot(ICommandSender sender, String[] args) throws CommandException {
        requireLength(args, 3, "/player slot <name> <1-9>");
        StaticPlayer player = player(args[1]);
        player.inventory.currentItem = parseInt(args[2], 1, 9) - 1;
        player.setItemStackToSlot(EntityEquipmentSlot.MAINHAND, player.inventory.getCurrentItem());
        reply(sender, "Selected hotbar slot " + args[2]);
    }

    private void offhand(ICommandSender sender, String[] args) throws CommandException {
        requireLength(args, 2, "/player offhand <name>");
        StaticPlayer player = player(args[1]);
        ItemStack main = player.getHeldItemMainhand();
        ItemStack off = player.getHeldItemOffhand();
        player.setHeldItem(EnumHand.MAIN_HAND, off);
        player.setHeldItem(EnumHand.OFF_HAND, main);
        reply(sender, "Swapped the selected hotbar stack with the offhand of " + player.getName());
    }

    private void sneak(ICommandSender sender, String[] args) throws CommandException {
        requireLength(args, 3, "/player sneak <name> <true|false>");
        StaticPlayer player = player(args[1]);
        boolean enabled;
        if ("true".equalsIgnoreCase(args[2]) || "on".equalsIgnoreCase(args[2])) enabled = true;
        else if ("false".equalsIgnoreCase(args[2]) || "off".equalsIgnoreCase(args[2])) enabled = false;
        else throw new CommandException("Expected true/false or on/off");
        player.setSneaking(enabled);
        player.getServerWorld().getEntityTracker().sendToTracking(player,
            new SPacketEntityMetadata(player.getEntityId(), player.getDataManager(), true));
        reply(sender, "Sneaking for " + player.getName() + " is " + (enabled ? "ON" : "OFF"));
    }

    private void gameMode(ICommandSender sender, String[] args) throws CommandException {
        requireLength(args, 3, "/player gamemode <name> <survival|creative|adventure>");
        StaticPlayer player = player(args[1]);
        GameType type;
        if ("survival".equalsIgnoreCase(args[2]) || "s".equalsIgnoreCase(args[2]) || "0".equals(args[2]))
            type = GameType.SURVIVAL;
        else if ("creative".equalsIgnoreCase(args[2]) || "c".equalsIgnoreCase(args[2]) || "1".equals(args[2]))
            type = GameType.CREATIVE;
        else if ("adventure".equalsIgnoreCase(args[2]) || "a".equalsIgnoreCase(args[2]) || "2".equals(args[2]))
            type = GameType.ADVENTURE;
        else throw new CommandException("Expected survival, creative or adventure");
        player.interactionManager.setGameType(type);
        reply(sender, "Set game mode of " + player.getName() + " to " + type.getName());
    }

    private void pickup(ICommandSender sender, String[] args) throws CommandException {
        requireLength(args, 3, "/player pickup <name> <on|off|status>");
        StaticPlayer player = player(args[1]);
        try {
            reply(sender, automation.pickup(player, args[2].toLowerCase(Locale.ROOT)));
        } catch (IllegalArgumentException e) {
            throw new CommandException(e.getMessage());
        }
    }

    private void chunkLoad(ICommandSender sender, String[] args) throws CommandException {
        if (args.length < 2 || args.length > 3)
            throw new WrongUsageException("/player chunkload <on [radius]|off|status>");
        String action = args[1].toLowerCase(Locale.ROOT);
        try {
            if ("on".equals(action)) {
                int radius = args.length == 3 ? parseInt(args[2], 0, ChunkLoadingManager.MAX_RADIUS)
                    : chunkLoading.getRadius();
                reply(sender, "Warning: forced chunks keep entities, tile entities and redstone ticking even with no real players");
                reply(sender, chunkLoading.setEnabled(true, radius));
            } else if ("off".equals(action)) {
                if (args.length != 2) throw new WrongUsageException("/player chunkload off");
                reply(sender, chunkLoading.setEnabled(false, chunkLoading.getRadius()));
            } else if ("status".equals(action)) {
                if (args.length != 2) throw new WrongUsageException("/player chunkload status");
                reply(sender, chunkLoading.status());
            } else throw new CommandException("Expected on, off or status");
        } catch (IllegalArgumentException e) {
            throw new CommandException(e.getMessage());
        }
    }

    private void drop(ICommandSender sender, String[] args) throws CommandException {
        if (args.length != 2 && args.length != 3)
            throw new WrongUsageException("/player drop <name> [amount|one|stack|all]");
        StaticPlayer player = player(args[1]);
        String mode = args.length == 3 ? args[2].toLowerCase(Locale.ROOT) : "one";
        if ("all".equals(mode)) {
            for (int i = 0; i < player.inventory.getSizeInventory(); i++) {
                ItemStack stack = player.inventory.removeStackFromSlot(i);
                if (!stack.isEmpty()) player.dropItem(stack, false, true);
            }
        } else if ("one".equals(mode) || "stack".equals(mode)) {
            player.dropItem("stack".equals(mode));
        } else {
            int amount = parseInt(mode, 1);
            ItemStack held = player.getHeldItemMainhand();
            if (held.isEmpty()) throw new CommandException("The main hand is empty");
            ItemStack dropped = held.splitStack(Math.min(amount, held.getCount()));
            if (held.isEmpty()) player.setHeldItem(EnumHand.MAIN_HAND, ItemStack.EMPTY);
            player.dropItem(dropped, false, true);
        }
        reply(sender, "Dropped items");
    }

    private void give(ICommandSender sender, String[] args) throws CommandException {
        if (args.length < 3 || args.length > 5)
            throw new WrongUsageException("/player give <name> <item> [amount] [metadata]");
        StaticPlayer player = player(args[1]);
        net.minecraft.item.Item item = getItemByText(sender, args[2]);
        int amount = args.length >= 4 ? parseInt(args[3], 1, 2304) : 1;
        int metadata = args.length == 5 ? parseInt(args[4], 0, Short.MAX_VALUE) : 0;
        ItemStack stack = new ItemStack(item, amount, metadata);
        int requested = stack.getCount();
        player.inventory.addItemStackToInventory(stack);
        int added = requested - stack.getCount();
        if (added == 0) throw new CommandException("Inventory is full; no items were added");
        if (!stack.isEmpty())
            throw new CommandException("Inventory became full: added " + added + ", rejected " + stack.getCount());
        reply(sender, "Gave " + item.getRegistryName() + " x" + added + " to " + player.getName());
    }

    private void inventory(ICommandSender sender, String[] args) throws CommandException {
        requireLength(args, 2, "/player inventory <name>");
        EntityPlayerMP viewer = getCommandSenderAsPlayer(sender);
        StaticPlayer target = player(args[1]);
        viewer.displayGUIChest(new StaticPlayerInventory(target, manager));
        reply(sender, "Opened inventory of " + target.getName());
    }

    private void teleport(ICommandSender sender, String[] args) throws CommandException {
        if (args.length != 5 && args.length != 7)
            throw new WrongUsageException("/player tp <name> <x> <y> <z> [yaw pitch]");
        StaticPlayer player = player(args[1]);
        double x = parseDouble(player.posX, args[2], true);
        double y = parseDouble(player.posY, args[3], false);
        double z = parseDouble(player.posZ, args[4], true);
        float yaw = args.length == 7 ? (float) parseDouble(args[5]) : player.rotationYaw;
        float pitch = args.length == 7 ? (float) parseDouble(args[6], -90.0D, 90.0D) : player.rotationPitch;
        requireLoaded(player.getServerWorld(), new BlockPos(x, y, z));
        player.setLocationAndAngles(x, y, z, yaw, pitch);
        player.rotationYawHead = yaw;
        chunkLoading.relocate(player);
        syncRotationAndPosition(player);
        reply(sender, "Teleported " + player.getName());
    }

    private void look(ICommandSender sender, String[] args) throws CommandException {
        if (args.length != 4 && args.length != 5)
            throw new WrongUsageException("/player look <name> <yaw> <pitch> OR /player look <name> <x> <y> <z>");
        StaticPlayer player = player(args[1]);
        float yaw;
        float pitch;
        if (args.length == 4) {
            yaw = MathHelper.wrapDegrees((float) parseDouble(args[2]));
            pitch = (float) parseDouble(args[3], -90.0D, 90.0D);
        } else {
            double x = parseDouble(args[2]);
            double y = parseDouble(args[3]);
            double z = parseDouble(args[4]);
            requireLoaded(player, new BlockPos(x, y, z));
            double dx = x - player.posX;
            double dy = y - (player.posY + player.getEyeHeight());
            double dz = z - player.posZ;
            double horizontal = Math.sqrt(dx * dx + dz * dz);
            yaw = MathHelper.wrapDegrees((float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0D));
            pitch = MathHelper.wrapDegrees((float) -Math.toDegrees(Math.atan2(dy, horizontal)));
        }
        player.rotationYaw = yaw;
        player.rotationYawHead = yaw;
        player.renderYawOffset = yaw;
        player.rotationPitch = pitch;
        syncRotationAndPosition(player);
        reply(sender, String.format(Locale.ROOT, "%s now looks at yaw %.1f pitch %.1f", player.getName(), yaw, pitch));
    }

    private void skin(MinecraftServer server, ICommandSender sender, String[] args) throws CommandException {
        if (args.length < 2 || args.length > 3)
            throw new WrongUsageException("/player skin <name> [sourcePlayer|refresh|reset]");
        StaticPlayer target = player(args[1]);
        String option = args.length == 3 ? args[2] : target.getName();
        if ("reset".equalsIgnoreCase(option)) {
            skins.reset(server, target);
            reply(sender, "Reset skin of " + target.getName() + " to the UUID-based default");
            return;
        }
        boolean refresh = "refresh".equalsIgnoreCase(option);
        String source = refresh ? target.getName() : option;
        reply(sender, "Skin request queued for " + source + "; it will not block the server thread");
        skins.applyPlayerSkin(server, target, source, refresh,
            (success, message) -> reply(sender, (success ? "Skin: " : "Skin error: ") + message));
    }

    private void automate(ICommandSender sender, String[] args, boolean mining) throws CommandException {
        if (args.length != 8) throw new WrongUsageException(
            "/player " + (mining ? "mine" : "build") + " <name> <x1> <y1> <z1> <x2> <y2> <z2>");
        StaticPlayer player = player(args[1]);
        BlockPos first = pos(args, 2);
        BlockPos second = pos(args, 5);
        try {
            String result = mining ? automation.startMine(player, first, second)
                : automation.startBuild(player, first, second);
            reply(sender, result);
            reply(sender, "Warning: large automation tasks can affect TPS; use /player task " + player.getName()
                + " status|pause|resume|stop to control it");
        } catch (IllegalArgumentException e) {
            throw new CommandException(e.getMessage());
        }
    }

    private void task(ICommandSender sender, String[] args) throws CommandException {
        requireLength(args, 3, "/player task <name> <status|pause|resume|stop>");
        player(args[1]);
        try {
            reply(sender, automation.control(args[1], args[2].toLowerCase(Locale.ROOT)));
        } catch (IllegalArgumentException e) {
            throw new CommandException(e.getMessage());
        }
    }

    private static void syncRotationAndPosition(StaticPlayer player) {
        player.getServerWorld().getEntityTracker().sendToTracking(player, new SPacketEntityTeleport(player));
        player.getServerWorld().getEntityTracker().sendToTracking(player,
            new SPacketEntityHeadLook(player, (byte) (player.rotationYawHead * 256.0F / 360.0F)));
    }

    private StaticPlayer player(String name) throws CommandException {
        StaticPlayer result = manager.get(name);
        if (result == null || result.isDead) throw new CommandException("Static player not found: " + name);
        return result;
    }

    private static float[] hit(String[] args, int start) throws NumberInvalidException {
        if (args.length < start + 3) return new float[] { 0.5F, 0.5F, 0.5F };
        return new float[] { (float) parseDouble(args[start], 0.0D, 1.0D),
            (float) parseDouble(args[start + 1], 0.0D, 1.0D),
            (float) parseDouble(args[start + 2], 0.0D, 1.0D) };
    }

    private static BlockPos pos(String[] args, int start) throws NumberInvalidException {
        return new BlockPos(parseInt(args[start]), parseInt(args[start + 1]), parseInt(args[start + 2]));
    }

    private static EnumFacing parseFace(String value) throws CommandException {
        EnumFacing face = EnumFacing.byName(value);
        if (face == null) throw new CommandException("Invalid face: " + value);
        return face;
    }

    private static boolean isHand(String value) {
        return "main".equalsIgnoreCase(value) || "mainhand".equalsIgnoreCase(value) || "off".equalsIgnoreCase(value)
            || "offhand".equalsIgnoreCase(value);
    }

    private static EnumHand parseHand(String value) throws CommandException {
        if ("main".equalsIgnoreCase(value) || "mainhand".equalsIgnoreCase(value)) return EnumHand.MAIN_HAND;
        if ("off".equalsIgnoreCase(value) || "offhand".equalsIgnoreCase(value)) return EnumHand.OFF_HAND;
        throw new CommandException("Expected main or off");
    }

    private static void validateName(String name) throws CommandException {
        if (!name.matches("[A-Za-z0-9_]{1,16}"))
            throw new CommandException("Names may contain A-Z, a-z, 0-9 and underscore, up to 16 characters");
    }

    private static void requireLoaded(StaticPlayer player, BlockPos pos) throws CommandException {
        requireLoaded(player.getServerWorld(), pos);
    }

    private static void requireLoaded(WorldServer world, BlockPos pos) throws CommandException {
        if (world.getChunkProvider().getLoadedChunk(pos.getX() >> 4, pos.getZ() >> 4) == null)
            throw new CommandException("Target chunk is not loaded; operation refused without loading it");
    }

    private static void requireLength(String[] args, int length, String usage) throws WrongUsageException {
        if (args.length != length) throw new WrongUsageException(usage);
    }

    private static String coordinates(BlockPos pos) {
        return pos.getX() + " " + pos.getY() + " " + pos.getZ();
    }

    private static void reply(ICommandSender sender, String text) {
        sender.sendMessage(new TextComponentString("[StaticPlayer] " + text));
    }

    @Override
    public List<String> getTabCompletions(MinecraftServer server, ICommandSender sender, String[] args,
        BlockPos targetPos) {
        if (args.length == 1) return getListOfStringsMatchingLastWord(args,
            "spawn", "remove", "list", "attack", "break", "place", "use", "slot", "offhand", "sneak",
            "gamemode", "pickup", "chunkload", "drop", "give", "inventory", "tp", "look", "skin", "mine",
            "build", "task");
        if (args.length == 2 && !"spawn".equalsIgnoreCase(args[0]) && !"list".equalsIgnoreCase(args[0])
            && !"chunkload".equalsIgnoreCase(args[0])) {
            List<String> names = new ArrayList<>();
            for (StaticPlayer player : manager.all()) names.add(player.getName());
            return getListOfStringsMatchingLastWord(args, names);
        }
        if (args.length == 3 && "drop".equalsIgnoreCase(args[0]))
            return getListOfStringsMatchingLastWord(args, "one", "stack", "all");
        if (args.length == 3 && "give".equalsIgnoreCase(args[0]))
            return getListOfStringsMatchingLastWord(args, net.minecraft.item.Item.REGISTRY.getKeys());
        if (args.length == 3 && "skin".equalsIgnoreCase(args[0]))
            return getListOfStringsMatchingLastWord(args, "refresh", "reset");
        if (args.length == 3 && "task".equalsIgnoreCase(args[0]))
            return getListOfStringsMatchingLastWord(args, "status", "pause", "resume", "stop");
        if (args.length == 3 && "pickup".equalsIgnoreCase(args[0]))
            return getListOfStringsMatchingLastWord(args, "on", "off", "status");
        if (args.length == 3 && "sneak".equalsIgnoreCase(args[0]))
            return getListOfStringsMatchingLastWord(args, "true", "false");
        if (args.length == 3 && "gamemode".equalsIgnoreCase(args[0]))
            return getListOfStringsMatchingLastWord(args, "survival", "creative", "adventure");
        if (args.length == 2 && "chunkload".equalsIgnoreCase(args[0]))
            return getListOfStringsMatchingLastWord(args, "on", "off", "status");
        if (args.length == 3 && "chunkload".equalsIgnoreCase(args[0]) && "on".equalsIgnoreCase(args[1]))
            return getListOfStringsMatchingLastWord(args, "0", "1", "2", "3");
        return Collections.emptyList();
    }
}
