package dev.shadowsoffire.apothic_enchanting.library;

import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Set;

import dev.shadowsoffire.apothic_enchanting.ApothicEnchanting;
import dev.shadowsoffire.apothic_enchanting.Ench.Tiles;
import dev.shadowsoffire.placebo.network.VanillaPacketDispatcher;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.HolderLookup.RegistryLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NumericTag;
import net.minecraft.nbt.Tag;
import net.minecraft.util.ExtraCodecs;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.fabricmc.fabric.api.transfer.v1.item.ItemVariant;
import net.fabricmc.fabric.api.transfer.v1.storage.Storage;
import net.fabricmc.fabric.api.transfer.v1.storage.StorageView;
import net.fabricmc.fabric.api.transfer.v1.transaction.TransactionContext;
import net.fabricmc.fabric.api.transfer.v1.transaction.base.SnapshotParticipant;

public abstract class EnchLibraryTile extends BlockEntity {

    private Tag retainedPoints = new CompoundTag();
    private Tag retainedLevels = new CompoundTag();

    protected final Object2IntMap<Holder<Enchantment>> points = new Object2IntOpenHashMap<>();
    protected final Object2IntMap<Holder<Enchantment>> maxLevels = new Object2IntOpenHashMap<>();
    protected final Object2IntMap<Identifier> unresolvedPoints = new Object2IntOpenHashMap<>();
    protected final Object2IntMap<Identifier> unresolvedLevels = new Object2IntOpenHashMap<>();
    protected final Set<EnchLibraryContainer> activeContainers = new HashSet<>();
    protected final Storage<ItemVariant> itemStorage = new EnchLibStorage();
    protected final int maxLevel;
    protected final int maxPoints;

    public EnchLibraryTile(BlockEntityType<?> type, BlockPos pos, BlockState state, int maxLevel) {
        super(type, pos, state);
        this.maxLevel = maxLevel;
        this.maxPoints = levelToPoints(maxLevel);
    }

    /**
     * Inserts a book into this library.
     * Handles the updating of the points and max levels maps.
     * Extra enchantment levels that cannot be voided will be destroyed.
     *
     * @param book An enchanted book
     */
    public void depositBook(ItemStack book) {
        tryDepositBook(book);
    }

    boolean tryDepositBook(ItemStack book) {
        if (!book.is(Items.ENCHANTED_BOOK) || !applyBookDeposit(book)) return false;
        this.setChanged();
        VanillaPacketDispatcher.dispatchTEToNearbyPlayers(this);
        return true;
    }

    /**
     * Core deposit math, separated from the side effects so both the legacy {@link #depositBook}
     * entry point and the transactional {@link EnchLibStorage} path can share it.
     * Returns whether the book was accepted. Upstream libraries consume valid books even at capacity.
     */
    private boolean applyBookDeposit(ItemStack book) {
        ItemEnchantments enchs = EnchantmentHelper.getEnchantmentsForCrafting(book);
        if (enchs.isEmpty() || !(retainedPoints instanceof CompoundTag rawPoints) || !(retainedLevels instanceof CompoundTag rawLevels)) return false;
        for (var entry : enchs.entrySet()) {
            var key = entry.getKey().unwrapKey();
            if (key.isPresent() && (rawPoints.contains(key.get().identifier().toString())
                    || rawLevels.contains(key.get().identifier().toString()))) return false;
        }
        for (Object2IntMap.Entry<Holder<Enchantment>> e : enchs.entrySet()) {
            int current = this.points.getInt(e.getKey());
            long total = (long) current + levelToPoints(e.getIntValue());
            this.points.put(e.getKey(), Math.max(current, (int) Math.min(this.maxPoints, total)));
            int learned = Math.min(this.getEnchantmentCap(e.getKey()), e.getIntValue());
            this.maxLevels.put(e.getKey(), Math.max(this.maxLevels.getInt(e.getKey()), learned));
        }
        return true;
    }

    /**
     * Sets the level on the provided itemstack to the requested level.
     * Does nothing if the operation is impossible.
     * Decrements point values equal to the amount of points required to jump between the current level and the requested level.
     */
    public void extractEnchant(ItemStack stack, Holder<Enchantment> ench, int level) {
        int curLvl = EnchantmentHelper.getEnchantmentsForCrafting(stack).getLevel(ench);
        if (stack.isEmpty() || !this.canExtract(ench, level, curLvl) || level == curLvl) return;
        ItemEnchantments.Mutable enchs = new ItemEnchantments.Mutable(EnchantmentHelper.getEnchantmentsForCrafting(stack));
        enchs.set(ench, level);
        EnchantmentHelper.setEnchantments(stack, enchs.toImmutable());
        this.points.put(ench, Math.max(0, this.points.getInt(ench) - levelToPoints(level) + levelToPoints(curLvl))); // Safety, should never be below zero anyway.

        if (!this.level.isClientSide()) {
            VanillaPacketDispatcher.dispatchTEToNearbyPlayers(this);
        }

        this.setChanged();
    }

    /**
     * Checks if this level of an enchantment can be extracted from this library, given the current level of the enchantment on the item.
     *
     * @param ench         The enchantment being extracted
     * @param level        The desired target level
     * @param currentLevel The current level of this enchantment on the item being applied to.
     * @return If this level of this enchantment can be extracted.
     */
    public boolean canExtract(Holder<Enchantment> ench, int level, int currentLevel) {
        return currentLevel >= 0 && level > currentLevel && this.getMax(ench) >= level && this.points.getInt(ench) >= levelToPoints(level) - levelToPoints(currentLevel);
    }

    /**
     * Converts an enchantment level into the corresponding point value.
     *
     * @param level The level to convert.
     * @return 2^(level - 1)
     */
    public static int levelToPoints(int level) {
        if (level <= 0) return 0;
        return level > 31 ? Integer.MAX_VALUE : 1 << (level - 1);
    }

    private Tag saveBalances(Object2IntMap<Holder<Enchantment>> known, Object2IntMap<Identifier> missing, Tag retained) {
        if (!(retained instanceof CompoundTag compound)) return retained.copy();
        CompoundTag tag = compound.copy();
        for (var entry : missing.object2IntEntrySet()) tag.putInt(entry.getKey().toString(), entry.getIntValue());
        for (var entry : known.object2IntEntrySet()) {
            entry.getKey().unwrapKey().ifPresent(key -> tag.putInt(key.identifier().toString(), entry.getIntValue()));
        }
        return tag;
    }

    private Tag loadBalances(Tag raw, Object2IntMap<Holder<Enchantment>> known,
            Object2IntMap<Identifier> missing, RegistryLookup<Enchantment> lookup) {
        known.clear();
        missing.clear();
        if (!(raw instanceof CompoundTag saved)) return raw.copy();
        CompoundTag retained = saved.copy();
        for (String key : saved.keySet()) {
            Identifier id = Identifier.tryParse(key);
            if (id == null || !id.toString().equals(key) || !(saved.get(key) instanceof NumericTag number)) continue;
            double value = number.doubleValue();
            if (value < 0 || value > Integer.MAX_VALUE || value != (int) value) continue;
            var holder = lookup.get(ResourceKey.create(Registries.ENCHANTMENT, id));
            if (holder.isPresent()) known.put(holder.get(), (int) value);
            else missing.put(id, (int) value);
            retained.remove(key);
        }
        return retained;
    }

    public Object2IntMap<Identifier> getUnresolvedPoints() {
        return unresolvedPoints;
    }

    public Object2IntMap<Identifier> getUnresolvedLevels() {
        return unresolvedLevels;
    }

    @Override
    protected void saveAdditional(ValueOutput output) {
        super.saveAdditional(output);
        output.store("points", ExtraCodecs.NBT, saveBalances(this.points, this.unresolvedPoints, this.retainedPoints));
        output.store("levels", ExtraCodecs.NBT, saveBalances(this.maxLevels, this.unresolvedLevels, this.retainedLevels));
    }

    @Override
    @SuppressWarnings("deprecation")
    protected void loadAdditional(ValueInput input) {
        super.loadAdditional(input);
        RegistryLookup<Enchantment> lookup = input.lookup().lookupOrThrow(Registries.ENCHANTMENT);
        this.retainedPoints = loadBalances(input.read("points", ExtraCodecs.NBT).orElseGet(CompoundTag::new), this.points, this.unresolvedPoints, lookup);
        this.retainedLevels = loadBalances(input.read("levels", ExtraCodecs.NBT).orElseGet(CompoundTag::new), this.maxLevels, this.unresolvedLevels, lookup);
        // Invoked on both the chunk-sync path (via the default handleUpdateTag → loadWithComponents)
        // and the incremental packet path (ClientPacketListener.handleBlockEntityData → loadWithComponents).
        // activeContainers is empty during disk-load, so this is a no-op there.
        this.activeContainers.forEach(EnchLibraryContainer::onChanged);
    }

    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        CompoundTag tag = super.getUpdateTag(registries);
        tag.put("points", saveBalances(this.points, this.unresolvedPoints, this.retainedPoints));
        tag.put("levels", saveBalances(this.maxLevels, this.unresolvedLevels, this.retainedLevels));
        return tag;
    }

    @Override
    public ClientboundBlockEntityDataPacket getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }

    public Object2IntMap<Holder<Enchantment>> getPointsMap() {
        return this.points;
    }

    public Object2IntMap<Holder<Enchantment>> getLevelsMap() {
        return this.maxLevels;
    }

    public void addListener(EnchLibraryContainer ctr) {
        this.activeContainers.add(ctr);
    }

    public void removeListener(EnchLibraryContainer ctr) {
        this.activeContainers.remove(ctr);
    }

    public int getMax(Holder<Enchantment> ench) {
        return Math.min(this.getEnchantmentCap(ench), this.maxLevels.getInt(ench));
    }

    public int getEnchantmentCap(Holder<Enchantment> ench) {
        return Math.min(this.maxLevel, ApothicEnchanting.getEnchInfo(ench).getMaxLevel(ench));
    }

    public Storage<ItemVariant> getItemStorage(Direction dir) {
        return this.itemStorage;
    }

    /**
     * Snapshot of the library's mutable point/level state, captured by {@link EnchLibStorage}
     * before any transactional deposit.
     */
    private record LibrarySnapshot(Object2IntOpenHashMap<Holder<Enchantment>> points, Object2IntOpenHashMap<Holder<Enchantment>> maxLevels) {}

    /**
     * Write-only storage sink that deposits any inserted enchanted book into the library.
     */
    private class EnchLibStorage extends SnapshotParticipant<LibrarySnapshot> implements Storage<ItemVariant> {

        @Override
        public long insert(ItemVariant resource, long maxAmount, TransactionContext transaction) {
            if (maxAmount <= 0 || !resource.isOf(Items.ENCHANTED_BOOK)) return 0;
            ItemStack book = resource.toStack(1);
            ItemEnchantments enchs = EnchantmentHelper.getEnchantmentsForCrafting(book);
            if (enchs.isEmpty()) return 0;
            updateSnapshots(transaction);
            return applyBookDeposit(book) ? 1 : 0;
        }

        @Override
        public long extract(ItemVariant resource, long maxAmount, TransactionContext transaction) {
            return 0;
        }

        @Override
        public Iterator<StorageView<ItemVariant>> iterator() {
            return Collections.emptyIterator();
        }

        @Override
        protected LibrarySnapshot createSnapshot() {
            return new LibrarySnapshot(
                new Object2IntOpenHashMap<>(EnchLibraryTile.this.points),
                new Object2IntOpenHashMap<>(EnchLibraryTile.this.maxLevels));
        }

        @Override
        protected void readSnapshot(LibrarySnapshot snapshot) {
            EnchLibraryTile.this.points.clear();
            EnchLibraryTile.this.points.putAll(snapshot.points());
            EnchLibraryTile.this.maxLevels.clear();
            EnchLibraryTile.this.maxLevels.putAll(snapshot.maxLevels());
        }

        @Override
        protected void onFinalCommit() {
            VanillaPacketDispatcher.dispatchTEToNearbyPlayers(EnchLibraryTile.this);
            EnchLibraryTile.this.setChanged();
        }
    }

    public static class BasicLibraryTile extends EnchLibraryTile {

        public BasicLibraryTile(BlockPos pos, BlockState state) {
            super(Tiles.LIBRARY, pos, state, 16);
        }

    }

    public static class EnderLibraryTile extends EnchLibraryTile {

        public EnderLibraryTile(BlockPos pos, BlockState state) {
            super(Tiles.ENDER_LIBRARY, pos, state, 31);
        }

    }

}
