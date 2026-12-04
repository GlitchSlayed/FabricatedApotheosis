package dev.shadowsoffire.apothic_enchanting.library;

import java.util.List;

import dev.shadowsoffire.apothic_enchanting.Ench;
import dev.shadowsoffire.placebo.menu.BlockEntityMenu;
import dev.shadowsoffire.placebo.payloads.ButtonClickPayload.IButtonContainer;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;

public class EnchLibraryContainer extends BlockEntityMenu<EnchLibraryTile> implements IButtonContainer {

    protected final Inventory playerInv;
    protected SimpleContainer ioInv = new SimpleContainer(3);
    protected Runnable notifier = null;

    public EnchLibraryContainer(int id, Inventory inv, BlockPos pos) {
        super(Ench.Menus.LIBRARY, id, inv, pos);
        this.playerInv = inv;
        this.tile.addListener(this);
        this.initCommon(inv);
    }

    @Override
    public void removed(Player player) {
        super.removed(player);
        if (this.tile != null) {
            this.tile.removeListener(this);
        }
        this.notifier = null;
        this.clearContainer(player, this.ioInv);
    }

    void initCommon(Inventory inv) {
        this.addSlot(new Slot(this.ioInv, 0, 142, 77){
            @Override
            public boolean mayPlace(ItemStack stack) {
                return stack.getItem() == Items.ENCHANTED_BOOK;
            }

            @Override
            public int getMaxStackSize() {
                return 1;
            }

            @Override
            public void setChanged() {
                super.setChanged();
                ItemStack book = this.getItem();
                if (book.isEmpty()) return;
                if (EnchLibraryContainer.this.level.isClientSide()) {
                    inv.player.level().playSound(inv.player, EnchLibraryContainer.this.pos, SoundEvents.ENCHANTMENT_TABLE_USE, SoundSource.NEUTRAL, 0.5F, 0.7F);
                } else if (EnchLibraryContainer.this.tile.tryDepositBook(book)) {
                    book.shrink(1);
                    if (book.isEmpty()) EnchLibraryContainer.this.ioInv.setItem(0, ItemStack.EMPTY);
                }
            }
        });
        this.addSlot(new Slot(this.ioInv, 1, 142, 106){
            @Override
            public boolean mayPlace(ItemStack stack) {
                return stack.getItem() == Items.ENCHANTED_BOOK;
            }

            @Override
            public int getMaxStackSize() {
                return 1;
            }
        });
        this.addSlot(new Slot(this.ioInv, 2, 142, 18){
            @Override
            public boolean mayPlace(ItemStack stack) {
                return true;
            }

            @Override
            public int getMaxStackSize() {
                return 1;
            }

            @Override
            public void setChanged() {
                EnchLibraryContainer.this.onChanged();
            }
        });
        this.addPlayerSlots(inv, 8, 148);
        this.mover.registerRule((stack, slot) -> slot == 0, 3, 39);
        this.mover.registerRule((stack, slot) -> slot == 1, 3, 39);
        this.mover.registerRule((stack, slot) -> slot == 2, 3, 39);
        this.mover.registerRule((stack, slot) -> stack.is(Items.ENCHANTED_BOOK), 0, 1);
        this.mover.registerRule((stack, slot) -> true, 2, 3);
        this.registerInvShuffleRules();
    }

    @Override
    public boolean stillValid(Player player) {
        if (this.tile == null || this.tile.isRemoved() || this.level == null || player.level() != this.level) {
            return false;
        }
        if (this.level.getBlockEntity(this.pos) != this.tile || !this.tile.getType().isValid(this.level.getBlockState(this.pos))) {
            return false;
        }
        return player.isWithinBlockInteractionRange(this.pos, 4.0);
    }

    public int getNumStoredEnchants() {
        return (int) this.tile.getPointsMap().values().intStream().filter(s -> s > 0).count();
    }

    public List<Object2IntMap.Entry<Holder<Enchantment>>> getPointsForDisplay() {
        return this.tile.getPointsMap().object2IntEntrySet().stream().filter(s -> s.getIntValue() > 0).toList();
    }

    public int getMaxLevel(Holder<Enchantment> enchant) {
        return this.tile.getMax(enchant);
    }

    public int getPointCap() {
        return this.tile.maxPoints;
    }

    public void setNotifier(Runnable r) {
        this.notifier = r;
    }

    public void onChanged() {
        if (this.notifier != null) this.notifier.run();
    }

    @Override
    public void onButtonClick(int id) {
        if (this.tile == null || this.tile.isRemoved() || !this.stillValid(this.playerInv.player)) return;
        boolean shift = (id & 0x80000000) == 0x80000000;
        int rawId = id & 0x7FFFFFFF;
        if (rawId < 0) return;

        var reg = this.level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT);
        Holder<Enchantment> ench = reg.get(rawId).orElse(null);
        if (ench == null) return;

        ItemStack outSlot = this.ioInv.getItem(1);
        if (!outSlot.isEmpty() && !outSlot.is(Items.ENCHANTED_BOOK)) return;

        int curLvl = EnchantmentHelper.getEnchantmentsForCrafting(outSlot).getLevel(ench);
        int maxAllowed = this.tile.getMax(ench);
        if (curLvl >= maxAllowed) return;

        long available = (long) this.tile.getPointsMap().getInt(ench) + EnchLibraryTile.levelToPoints(curLvl);
        int targetLevel = shift ? Math.min(maxAllowed, Long.SIZE - Long.numberOfLeadingZeros(available)) : curLvl + 1;
        if (targetLevel <= curLvl || targetLevel > maxAllowed) return;
        if (!this.tile.canExtract(ench, targetLevel, curLvl)) return;

        if (outSlot.isEmpty()) outSlot = new ItemStack(Items.ENCHANTED_BOOK);
        this.tile.extractEnchant(outSlot, ench, targetLevel);
        this.ioInv.setItem(1, outSlot);
    }
}
