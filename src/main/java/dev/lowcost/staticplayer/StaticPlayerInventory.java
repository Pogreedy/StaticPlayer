package dev.lowcost.staticplayer;

import javax.annotation.Nullable;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.inventory.IInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.util.text.ITextComponent;
import net.minecraft.util.text.TextComponentString;

/**
 * Adapts InventoryPlayer's 41 slots to a vanilla five-row container. The four trailing
 * slots are deliberately disabled padding, so no client-side GUI is required.
 */
public final class StaticPlayerInventory implements IInventory {

    private static final int PLAYER_SLOTS = 41;
    private static final int CONTAINER_SLOTS = 45;
    private final StaticPlayer owner;
    private final StaticPlayerManager manager;

    public StaticPlayerInventory(StaticPlayer owner, StaticPlayerManager manager) {
        this.owner = owner;
        this.manager = manager;
    }

    @Override
    public int getSizeInventory() {
        return CONTAINER_SLOTS;
    }

    @Override
    public boolean isEmpty() {
        return owner.inventory.isEmpty();
    }

    @Override
    public ItemStack getStackInSlot(int index) {
        return validPlayerSlot(index) ? owner.inventory.getStackInSlot(index) : ItemStack.EMPTY;
    }

    @Override
    public ItemStack decrStackSize(int index, int count) {
        return validPlayerSlot(index) ? owner.inventory.decrStackSize(index, count) : ItemStack.EMPTY;
    }

    @Override
    public ItemStack removeStackFromSlot(int index) {
        return validPlayerSlot(index) ? owner.inventory.removeStackFromSlot(index) : ItemStack.EMPTY;
    }

    @Override
    public void setInventorySlotContents(int index, ItemStack stack) {
        if (validPlayerSlot(index)) owner.inventory.setInventorySlotContents(index, stack);
    }

    @Override
    public int getInventoryStackLimit() {
        return owner.inventory.getInventoryStackLimit();
    }

    @Override
    public void markDirty() {
        owner.inventory.markDirty();
    }

    @Override
    public boolean isUsableByPlayer(EntityPlayer player) {
        return !owner.isDead && manager.get(owner.getName()) == owner;
    }

    @Override
    public void openInventory(EntityPlayer player) {}

    @Override
    public void closeInventory(EntityPlayer player) {}

    @Override
    public boolean isItemValidForSlot(int index, ItemStack stack) {
        return validPlayerSlot(index) && owner.inventory.isItemValidForSlot(index, stack);
    }

    @Override
    public int getField(int id) {
        return 0;
    }

    @Override
    public void setField(int id, int value) {}

    @Override
    public int getFieldCount() {
        return 0;
    }

    @Override
    public void clear() {
        owner.inventory.clear();
    }

    @Override
    public String getName() {
        return "Static Player: " + owner.getName();
    }

    @Override
    public boolean hasCustomName() {
        return true;
    }

    @Override
    public ITextComponent getDisplayName() {
        return new TextComponentString(getName());
    }

    @Nullable
    public StaticPlayer getOwner() {
        return owner;
    }

    private static boolean validPlayerSlot(int index) {
        return index >= 0 && index < PLAYER_SLOTS;
    }
}
