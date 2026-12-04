package dev.shadowsoffire.placebo.cap;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.mojang.serialization.DynamicOps;

import net.fabricmc.fabric.api.transfer.v1.item.ContainerStorage;
import net.fabricmc.fabric.api.transfer.v1.item.ItemVariant;
import net.fabricmc.fabric.api.transfer.v1.storage.Storage;
import net.fabricmc.fabric.api.transfer.v1.transaction.base.SnapshotParticipant;
import net.minecraft.core.NonNullList;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.util.ExtraCodecs;
import net.minecraft.world.Container;
import net.minecraft.world.ContainerHelper;
import net.minecraft.world.ItemStackWithSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.TypedEntityData;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;

/**
 * An internal inventory implementation that satisfies vanilla {@link Container}
 * and provides item handler-like operations and Fabric Transfer API storage via {@link #asStorage()}.
 */
public class InternalItemHandler extends SnapshotParticipant<NonNullList<ItemStack>> implements Container {

    private static final Logger LOGGER = LoggerFactory.getLogger(InternalItemHandler.class);
    private static final Set<String> ITEM_FIELDS = Set.of("id", "count", "components");
    private static final Set<String> SLOT_FIELDS = Set.of("id", "count", "components", "Slot");
    private static final String RETAINED = "apotheosis:unread_slots";
    private final List<CompoundTag> unreadSlots = new ArrayList<>();
    protected final NonNullList<ItemStack> items;
    protected int slotLimit = 64;

    public InternalItemHandler(int size) {
        this.items = NonNullList.withSize(size, ItemStack.EMPTY);
    }

    public InternalItemHandler(NonNullList<ItemStack> items) {
        this.items = items;
    }

    @Override
    public int getContainerSize() {
        return this.items.size();
    }

    public int size() {
        return this.items.size();
    }

    public int getSlots() {
        return this.items.size();
    }

    @Override
    public boolean isEmpty() {
        for (ItemStack stack : this.items) {
            if (!stack.isEmpty()) return false;
        }
        return true;
    }

    @Override
    public ItemStack getItem(int slot) {
        validateSlotIndex(slot);
        return this.items.get(slot);
    }

    public ItemStack getStackInSlot(int slot) {
        return getItem(slot);
    }

    @Override
    public ItemStack removeItem(int slot, int amount) {
        validateSlotIndex(slot);
        ItemStack current = this.items.get(slot);
        if (current.isEmpty() || amount <= 0) return ItemStack.EMPTY;

        ItemStack result = current.split(amount);
        if (current.isEmpty()) {
            this.items.set(slot, ItemStack.EMPTY);
        }
        onContentsChanged(slot, current);
        return result;
    }

    @Override
    public ItemStack removeItemNoUpdate(int slot) {
        validateSlotIndex(slot);
        ItemStack current = this.items.get(slot);
        if (current.isEmpty()) return ItemStack.EMPTY;
        this.items.set(slot, ItemStack.EMPTY);
        onContentsChanged(slot, current);
        return current;
    }

    @Override
    public void setItem(int slot, ItemStack stack) {
        validateSlotIndex(slot);
        ItemStack previous = this.items.get(slot);
        this.items.set(slot, stack);
        if (!stack.isEmpty() && stack.getCount() > getMaxStackSize(slot, stack)) {
            stack.setCount(getMaxStackSize(slot, stack));
        }
        onContentsChanged(slot, previous);
    }

    public void setStackInSlot(int slot, ItemStack stack) {
        setItem(slot, stack);
    }

    @Override
    public void setChanged() {
    }

    @Override
    public boolean stillValid(Player player) {
        return true;
    }

    @Override
    public void clearContent() {
        for (int i = 0; i < this.items.size(); i++) {
            setItem(i, ItemStack.EMPTY);
        }
    }

    public boolean isValid(int slot, ItemStack stack) {
        return canPlaceItem(slot, stack);
    }

    @Override
    public boolean canPlaceItem(int slot, ItemStack stack) {
        return true;
    }

    public int getSlotLimit(int slot) {
        return this.slotLimit;
    }

    public int getMaxStackSize(int slot, ItemStack stack) {
        return Math.min(getSlotLimit(slot), stack.getMaxStackSize());
    }

    public void setSlotLimit(int limit) {
        this.slotLimit = limit;
    }

    protected void onContentsChanged(int slot, ItemStack previousContents) {
    }

    protected void validateSlotIndex(int slot) {
        if (slot < 0 || slot >= this.items.size()) {
            throw new IndexOutOfBoundsException("Slot " + slot + " not in valid range - [0," + this.items.size() + ")");
        }
    }

    public ItemStack insertItem(int slot, ItemStack stack, boolean simulate) {
        if (stack.isEmpty()) return ItemStack.EMPTY;
        validateSlotIndex(slot);
        if (!canPlaceItem(slot, stack)) return stack;

        ItemStack existing = this.items.get(slot);
        int limit = getMaxStackSize(slot, stack);

        if (existing.isEmpty()) {
            int toInsert = Math.min(stack.getCount(), limit);
            if (!simulate) {
                ItemStack copy = stack.copyWithCount(toInsert);
                this.items.set(slot, copy);
                onContentsChanged(slot, ItemStack.EMPTY);
            }
            return stack.getCount() > toInsert ? stack.copyWithCount(stack.getCount() - toInsert) : ItemStack.EMPTY;
        }

        if (ItemStack.isSameItemSameComponents(existing, stack)) {
            int space = limit - existing.getCount();
            if (space <= 0) return stack;

            int toInsert = Math.min(stack.getCount(), space);
            if (!simulate) {
                existing.grow(toInsert);
                onContentsChanged(slot, existing);
            }
            return stack.getCount() > toInsert ? stack.copyWithCount(stack.getCount() - toInsert) : ItemStack.EMPTY;
        }

        return stack;
    }

    public ItemStack extractItem(int slot, int amount, boolean simulate) {
        if (amount <= 0) return ItemStack.EMPTY;
        validateSlotIndex(slot);

        ItemStack existing = this.items.get(slot);
        if (existing.isEmpty()) return ItemStack.EMPTY;

        int toExtract = Math.min(amount, existing.getCount());
        ItemStack result = existing.copyWithCount(toExtract);

        if (!simulate) {
            existing.shrink(toExtract);
            if (existing.isEmpty()) {
                this.items.set(slot, ItemStack.EMPTY);
            }
            onContentsChanged(slot, existing);
        }

        return result;
    }


    public void save(ValueOutput out) {
        ContainerHelper.saveAllItems(out, this.items);
        saveUnreadSlots(out);
    }

    private void saveUnreadSlots(ValueOutput out) {
        if (!this.unreadSlots.isEmpty()) out.store(RETAINED, CompoundTag.CODEC.listOf(), this.unreadSlots);
    }

    /** Normal contents drop separately. Carry unread records on the workstation item for a later registry or version. */
    public void preserveUnreadOnDrop(List<ItemStack> drops, BlockEntity tile, String inventoryKey) {
        if (unreadSlots.isEmpty()) return;
        for (ItemStack stack : drops) {
            if (!stack.is(tile.getBlockState().getBlock().asItem())) continue;
            var previous = stack.get(DataComponents.BLOCK_ENTITY_DATA);
            if (previous != null && previous.type() != tile.getType()) continue;
            CompoundTag data = previous == null ? new CompoundTag() : previous.copyTagWithoutId();
            CompoundTag inventory = data.getCompoundOrEmpty(inventoryKey);
            ListTag rows = new ListTag();
            for (CompoundTag row : unreadSlots) rows.add(row.copy());
            inventory.put(RETAINED, rows);
            data.put(inventoryKey, inventory);
            stack.set(DataComponents.BLOCK_ENTITY_DATA, TypedEntityData.of(tile.getType(), data));
            return;
        }
    }

    public void load(ValueInput in) {
        var staged = NonNullList.withSize(this.size(), ItemStack.EMPTY);
        List<CompoundTag> pending = new ArrayList<>();
        var ops = in.lookup().createSerializationContext(NbtOps.INSTANCE);
        readLayout(in, "Items", staged, pending, ops);
        readLayout(in, "stacks", staged, pending, ops);
        Tag retained = in.read(RETAINED, ExtraCodecs.NBT).orElse(null);
        if (retained instanceof ListTag rows) {
            for (Tag value : rows) {
                if (value instanceof CompoundTag row) {
                    CompoundTag copy = row.copy();
                    if (!restore(copy, staged, ops)) pending.add(copy);
                } else {
                    retainUnknown(pending, RETAINED, value);
                }
            }
        } else if (retained != null) {
            retainUnknown(pending, RETAINED, retained);
        }
        for (int i = 0; i < staged.size(); i++) this.items.set(i, staged.get(i));
        if (!pending.isEmpty() && !this.unreadSlots.equals(pending)) {
            LOGGER.warn("Retained {} unread workstation inventory records under {}", pending.size(), RETAINED);
        }
        this.unreadSlots.clear();
        this.unreadSlots.addAll(pending);
    }

    private static void readLayout(ValueInput in, String key, NonNullList<ItemStack> staged,
            List<CompoundTag> pending, DynamicOps<Tag> ops) {
        Tag source = in.read(key, ExtraCodecs.NBT).orElse(null);
        if (source == null) return;
        if (!(source instanceof ListTag rows)) {
            retainUnknown(pending, key, source);
            return;
        }
        for (int index = 0; index < rows.size(); index++) {
            CompoundTag row = new CompoundTag();
            row.put("value", rows.get(index).copy());
            if ("stacks".equals(key)) row.putInt("index", index);
            if (!restore(row, staged, ops)) pending.add(row);
        }
    }

    private static void retainUnknown(List<CompoundTag> pending, String key, Tag value) {
        CompoundTag raw = new CompoundTag();
        raw.put(key, value.copy());
        pending.add(raw);
    }

    // NeoForge uses a positional list including empty stacks. Fabric uses explicit vanilla slot numbers.
    private static boolean restore(CompoundTag row, NonNullList<ItemStack> staged, DynamicOps<Tag> ops) {
        if (row.getBooleanOr("conflict", false)) return false;
        try {
            return decodeSlot(row, staged, ops);
        } catch (RuntimeException ex) {
            // Third-party component codecs may throw instead of returning a DataResult error.
            LOGGER.debug("Retaining undecodable workstation item", ex);
            return false;
        }
    }

    private static boolean decodeSlot(CompoundTag row, NonNullList<ItemStack> staged, DynamicOps<Tag> ops) {
        Tag value = row.get("value");
        if (!(value instanceof CompoundTag encoded)) return false;
        // Record codecs ignore unknown top-level fields. A re-save would discard them.
        boolean positional = row.contains("index");
        if (!(positional ? ITEM_FIELDS : SLOT_FIELDS).containsAll(encoded.keySet())) return false;
        int slot;
        ItemStack stack;
        if (positional) {
            slot = row.getIntOr("index", -1);
            if (encoded.isEmpty()) return true;
            stack = ItemStack.CODEC.parse(ops, value).result().orElse(null);
        } else {
            var decoded = ItemStackWithSlot.CODEC.parse(ops, value).result();
            if (decoded.isEmpty()) return false;
            slot = decoded.get().slot();
            stack = decoded.get().stack();
        }
        if (stack == null || stack.isEmpty() || slot < 0 || slot >= staged.size()) return false;
        if (!staged.get(slot).isEmpty()) {
            // Mixed layouts can describe the same stack twice. Keep the evidence for repair
            // without spawning a second copy after the visible stack is removed.
            row.putBoolean("conflict", true);
            return false;
        }
        staged.set(slot, stack);
        return true;
    }

    // Fabric Transfer API implementation
    @Override
    protected NonNullList<ItemStack> createSnapshot() {
        NonNullList<ItemStack> snapshot = NonNullList.withSize(this.items.size(), ItemStack.EMPTY);
        for (int i = 0; i < this.items.size(); i++) {
            snapshot.set(i, this.items.get(i).copy());
        }
        return snapshot;
    }

    @Override
    protected void readSnapshot(NonNullList<ItemStack> snapshot) {
        for (int i = 0; i < this.items.size(); i++) {
            this.items.set(i, snapshot.get(i).copy());
        }
    }

    public Storage<ItemVariant> asStorage() {
        return ContainerStorage.of(this, null);
    }

    @Override
    public java.util.Iterator<ItemStack> iterator() {
        return this.items.iterator();
    }
}
