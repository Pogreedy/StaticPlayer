package dev.lowcost.staticplayer;

import com.mojang.authlib.GameProfile;
import net.minecraft.entity.Entity;
import net.minecraft.entity.MoverType;
import net.minecraft.inventory.IInventory;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.util.FakePlayer;

/** A player-shaped entity with no periodic behavior whatsoever. */
public final class StaticPlayer extends FakePlayer {

    public StaticPlayer(WorldServer world, GameProfile profile) {
        super(world, profile);
        noClip = true;
        setNoGravity(true);
        setSilent(true);
    }

    /** WorldServer still calls this once per tick; deliberately do absolutely nothing. */
    @Override
    public void onUpdate() {}

    @Override
    public void onEntityUpdate() {}

    @Override
    public void move(MoverType type, double x, double y, double z) {}

    @Override
    public boolean canBeCollidedWith() {
        return false;
    }

    @Override
    public boolean canBePushed() {
        return false;
    }

    @Override
    public void applyEntityCollision(Entity entityIn) {}

    @Override
    public AxisAlignedBB getCollisionBoundingBox() {
        return null;
    }

    /** Containers may be activated, but a connectionless statue cannot own a GUI window. */
    @Override
    public void displayGUIChest(IInventory chestInventory) {}

    /** Fake players have no connection; game-mode changes only need server-side capabilities. */
    @Override
    public void sendPlayerAbilities() {}

    @Override
    public boolean isEntityInvulnerable(net.minecraft.util.DamageSource source) {
        return true;
    }
}
