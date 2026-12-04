package dev.shadowsoffire.apotheosis.socket.gem.storage;

import java.util.List;

import org.jetbrains.annotations.Nullable;

import dev.shadowsoffire.apotheosis.Apoth;
import dev.shadowsoffire.apotheosis.loot.LootCategory;
import dev.shadowsoffire.apotheosis.socket.gem.Gem;
import dev.shadowsoffire.apotheosis.socket.gem.GemRegistry;
import dev.shadowsoffire.apotheosis.socket.gem.Purity;
import dev.shadowsoffire.apotheosis.socket.gem.cutting.GemCuttingMenu;
import dev.shadowsoffire.apotheosis.socket.gem.cutting.GemCuttingRecipe;
import dev.shadowsoffire.apotheosis.socket.gem.cutting.PurityUpgradeRecipe;
import dev.shadowsoffire.placebo.dynreg.DynamicHolder;
import dev.shadowsoffire.placebo.menu.BlockEntityMenu;
import dev.shadowsoffire.placebo.menu.FilteredSlot;
import dev.shadowsoffire.placebo.payloads.ButtonClickPayload.IButtonContainer;
import net.minecraft.core.BlockPos;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.RecipeHolder;

public class GemCaseMenu extends BlockEntityMenu<GemCaseTile> implements IButtonContainer {

    public static final int INPUT_SLOT = 0;
    public static final int FILTER_SLOT = 1;
    public static final int FIRST_GEM_SLOT = 2;
    public static final int FIRST_UPGRADE_MAT_SLOT = 8;

    protected SimpleContainer ioInv = new SimpleContainer(2);
    protected Runnable notifier = null;

    @Nullable
    protected DynamicHolder<Gem> selectedGem = null;
    private boolean isQuickMoving = false;

    public boolean isQuickMoving() {
        return this.isQuickMoving;
    }

    public GemCaseMenu(int id, Inventory inv, BlockPos pos) {
        super(Apoth.Menus.GEM_CASE, id, inv, pos);
        this.tile.addListener(this);
        this.initCommon(inv);
    }

    public void setSelectedGem(DynamicHolder<Gem> gem) {
        this.selectedGem = gem;
        this.onChanged();
    }

    @Nullable
    public Gem getSelectedGem() {
        return this.selectedGem != null && this.selectedGem.isBound() ? this.selectedGem.get() : null;
    }

    public DynamicHolder<Gem> getSelectedGemHolder() {
        return this.selectedGem != null ? this.selectedGem : GemRegistry.INSTANCE.emptyHolder();
    }

    @Override
    public void removed(Player player) {
        super.removed(player);
        this.tile.removeListener(this);
        this.clearContainer(player, this.ioInv);
    }

    void initCommon(Inventory inv) {
        this.addSlot(new Slot(this.ioInv, 0, 142, 99){
            private boolean depositing = false;

            @Override
            public boolean mayPlace(ItemStack stack) {
                if (!stack.is(Apoth.Items.GEM)) return false;
                dev.shadowsoffire.apotheosis.socket.gem.UnsocketedGem gem = dev.shadowsoffire.apotheosis.socket.gem.UnsocketedGem.of(stack);
                return GemCaseTile.isStorableStack(stack, gem) && GemCaseMenu.this.tile.canStore(gem.gem(), gem.purity()) && GemCaseMenu.this.tile.getCount(gem.gem(), gem.purity()) < GemCaseMenu.this.tile.getMaxCount();
            }

            @Override
            public int getMaxStackSize() {
                return 64;
            }

            @Override
            public int getMaxStackSize(ItemStack stack) {
                dev.shadowsoffire.apotheosis.socket.gem.UnsocketedGem gem = dev.shadowsoffire.apotheosis.socket.gem.UnsocketedGem.of(stack);
                if (!GemCaseTile.isStorableStack(stack, gem) || !GemCaseMenu.this.tile.canStore(gem.gem(), gem.purity())) return 0;
                int remaining = GemCaseMenu.this.tile.getMaxCount() - GemCaseMenu.this.tile.getCount(gem.gem(), gem.purity());
                return Math.max(0, Math.min(super.getMaxStackSize(stack), remaining));
            }

            @Override
            public void setChanged() {
                super.setChanged();
                if (this.depositing) return;
                ItemStack stack = this.getItem();
                if (stack.isEmpty()) return;

                this.depositing = true;
                try {
                    int prev = stack.getCount();
                    if (!GemCaseMenu.this.level.isClientSide()) {
                        GemCaseMenu.this.tile.depositGem(stack);
                        if (stack.getCount() < prev) {
                            GemCaseMenu.this.level.playSound(null, GemCaseMenu.this.pos, SoundEvents.AMETHYST_BLOCK_BREAK, SoundSource.NEUTRAL, 0.5F, 0.7F);
                        }
                    }
                    if (stack.isEmpty()) {
                        GemCaseMenu.this.ioInv.setItem(0, ItemStack.EMPTY);
                    } else if (stack.getCount() != prev) {
                        GemCaseMenu.this.ioInv.setItem(0, stack);
                    }
                } finally {
                    this.depositing = false;
                }
            }
        });
        this.addSlot(new Slot(this.ioInv, 1, 142, 18){
            @Override
            public boolean mayPlace(ItemStack stack) {
                return !LootCategory.forItem(stack).isNone();
            }

            @Override
            public int getMaxStackSize() {
                return 1;
            }

            @Override
            public void setChanged() {
                GemCaseMenu.this.onChanged();
            }
        });

        for (Purity p : Purity.ALL_PURITIES) {
            this.addSlot(new GemCaseSlot(this, p, 21 + p.ordinal() * 18, 91));
        }

        // Upgrade materials are persistent storage on the tile, so the slots are backed by the tile's handler.
        // Change notifications are driven by the handler's onContentsChanged, which calls back into onChanged.
        for (int i = 0; i < GemCaseTile.UPGRADE_MAT_SLOTS; i++) {
            this.addSlot(new FilteredSlot(this.tile.getUpgradeMats(), i, -45 + 18 * (i % 2), 37 + 18 * (i / 2), this::isValidUpgradeMaterial));
        }

        this.addPlayerSlots(inv, 8, 148);

        this.mover.registerRule((stack, slot) -> slot == FILTER_SLOT, this.playerInvStart, this.slots.size());
        this.mover.registerRule((stack, slot) -> slot >= FIRST_GEM_SLOT && slot < FIRST_UPGRADE_MAT_SLOT, this.playerInvStart, this.slots.size());
        this.mover.registerRule((stack, slot) -> slot >= FIRST_UPGRADE_MAT_SLOT && slot < FIRST_UPGRADE_MAT_SLOT + GemCaseTile.UPGRADE_MAT_SLOTS, this.playerInvStart, this.slots.size());
        this.mover.registerRule((stack, slot) -> slot >= this.playerInvStart && stack.is(Apoth.Items.GEM), INPUT_SLOT, INPUT_SLOT + 1);
        this.mover.registerRule((stack, slot) -> slot >= this.playerInvStart && this.isValidUpgradeMaterial(stack), FIRST_UPGRADE_MAT_SLOT, FIRST_UPGRADE_MAT_SLOT + GemCaseTile.UPGRADE_MAT_SLOTS);
        this.mover.registerRule((stack, slot) -> !LootCategory.forItem(stack).isNone(), FILTER_SLOT, FILTER_SLOT + 1);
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

    public void setNotifier(Runnable r) {
        this.notifier = r;
    }

    public void onChanged() {
        if (this.notifier != null) {
            this.notifier.run();
        }
    }

    public int getGemCount(Gem gem) {
        return (int) Math.min(Integer.MAX_VALUE, getTotalGemCount(gem));
    }

    public long getTotalGemCount(Gem gem) {
        long sum = 0;
        for (Purity p : Purity.ALL_PURITIES) {
            sum += this.tile.getCount(gem, p);
        }
        return sum;
    }

    public int getGemCount(Gem gem, Purity p) {
        return this.tile.getCount(gem, p);
    }

    public ItemStack extractGem(Purity p, int count) {
        if (this.selectedGem == null || !this.selectedGem.isBound()) {
            return ItemStack.EMPTY;
        }
        return this.tile.extractGem(this.selectedGem, p, count);
    }

    @Nullable
    public GemUpgradeMatch getUpgradeMatch(Purity purity) {
        if (this.selectedGem == null || !this.selectedGem.isBound()) {
            return null;
        }
        return this.tile.getUpgradeMatch(this.selectedGem, purity);
    }

    /**
     * Returns the upgrade material currently held in the given slot of the tile's persistent material storage.
     */
    public ItemStack getUpgradeMaterial(int slot) {
        return this.tile.getUpgradeMats().getStackInSlot(slot);
    }

    @Override
    public void onQuickMove(ItemStack original, ItemStack remaining, Slot slot) {
        if (slot instanceof GemCaseSlot gss && this.selectedGem != null && this.selectedGem.isBound()) {
            int amount = original.getCount() - remaining.getCount();
            if (amount > 0) {
                this.tile.extractGem(this.selectedGem, gss.purity, amount);
            }
        }
        slot.setChanged();
    }

    @Override
    public ItemStack quickMoveStack(Player pPlayer, int pIndex) {
        this.isQuickMoving = true;
        try {
            Slot slot = this.getSlot(pIndex);
            if (slot instanceof GemCaseSlot) {
                this.mover.quickMoveStack(this, pPlayer, pIndex);
                return ItemStack.EMPTY; // Always abort after a single operation so we don't extract the entire inventory at once.
            }
            return this.mover.quickMoveStack(this, pPlayer, pIndex);
        } finally {
            this.isQuickMoving = false;
        }
    }

    public boolean isValidUpgradeMaterial(ItemStack stack) {
        List<RecipeHolder<GemCuttingRecipe>> recipes = GemCuttingMenu.getRecipes(this.level);
        for (RecipeHolder<GemCuttingRecipe> rec : recipes) {
            if (rec.value() instanceof PurityUpgradeRecipe purRec) {
                if (purRec.isValidLeftItem(null, stack) || purRec.isValidRightItem(null, stack)) {
                    return true;
                }
            }
        }
        return false;
    }

    @Override
    public void onButtonClick(int id) {
        // Try to upgrade the purity of the clicked gem. Do as many as possible if a shift-click is encoded in the button press.
        boolean shift = (id & 0x1000) != 0;
        Purity purity = Purity.BY_ID.apply(id & 0xFFF);

        if (this.selectedGem == null || !this.selectedGem.isBound() || purity == Purity.CRACKED) {
            return;
        }

        DynamicHolder<Gem> holder = this.selectedGem;
        int tries = shift ? 64 : 1;

        while (tries-- > 0) {
            boolean result = this.tile.upgradeGem(holder, purity);
            if (!result) {
                break;
            }

            this.level.playSound(null, this.pos, SoundEvents.AMETHYST_BLOCK_HIT, SoundSource.BLOCKS, 1, 1.5F + 0.35F * (1 - 2 * this.level.getRandom().nextFloat()));
        }

    }
}
