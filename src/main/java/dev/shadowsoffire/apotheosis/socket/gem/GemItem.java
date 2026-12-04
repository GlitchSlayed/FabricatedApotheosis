package dev.shadowsoffire.apotheosis.socket.gem;

import java.util.Arrays;
import java.util.Comparator;
import java.util.function.Consumer;

import org.jetbrains.annotations.Nullable;

import dev.shadowsoffire.apotheosis.Apoth.Components;
import dev.shadowsoffire.apotheosis.socket.SocketHelper;
import dev.shadowsoffire.apotheosis.util.ApothMiscUtil;
import dev.shadowsoffire.placebo.dynreg.DynamicHolder;
import dev.shadowsoffire.placebo.tabs.ITabFiller;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.SlotAccess;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ClickAction;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.neoforged.neoforge.common.util.AttributeTooltipContext;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;

public class GemItem extends Item implements ITabFiller {

    public static final String HAS_REFRESHED = "has_refreshed";
    public static final String UUID_ARRAY = "uuids";
    public static final String GEM = "gem";

    public GemItem(Properties pProperties) {
        super(pProperties);
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext ctx, net.minecraft.world.item.component.TooltipDisplay display, Consumer<Component> tooltip, TooltipFlag flag) {
        UnsocketedGem inst = UnsocketedGem.of(stack);
        if (!inst.isValid()) {
            tooltip.accept(Component.translatable("item.apotheosis.gem.unbound").withStyle(ChatFormatting.GRAY));
            return;
        }
        inst.addInformation(tooltip, AttributeTooltipContext.of(ApothMiscUtil.getClientPlayer(), ctx, display, flag));
    }

    @Override
    public Component getName(ItemStack pStack) {
        UnsocketedGem inst = UnsocketedGem.of(pStack);
        if (!inst.isValid()) {
            return super.getName(pStack);
        }
        MutableComponent comp = getGemName(pStack);
        comp = Component.translatable("item.apotheosis.gem." + inst.purity().getSerializedName(), comp);
        return comp.withStyle(Style.EMPTY.withColor(inst.purity().getColor()));
    }

    public MutableComponent getGemName(ItemStack stack) {
        String path = getGem(stack).getId().getPath();
        String fallback = path.substring(path.lastIndexOf('/') + 1).replace('_', ' ');
        return Component.translatableWithFallback(getGemDescriptionId(stack), fallback);
    }

    public String getGemDescriptionId(ItemStack pStack) {
        DynamicHolder<Gem> gem = getGem(pStack);
        if (!gem.isBound()) {
            return super.getDescriptionId();
        }
        return super.getDescriptionId() + "." + gem.getId();
    }

    @Override
    public boolean overrideOtherStackedOnMe(ItemStack stackedOn, ItemStack carried, Slot slot, ClickAction action, Player player, SlotAccess access) {
        return super.overrideOtherStackedOnMe(stackedOn, carried, slot, action, player, access);
    }

    @Override
    public boolean overrideStackedOnOther(ItemStack gemStack, Slot slot, ClickAction action, Player player) {
        if (action == ClickAction.SECONDARY && slot.allowModification(player) && slot.hasItem()) {
            ItemStack target = slot.getItem();
            ItemStack socketed = SocketHelper.socketGemInItem(target, gemStack);
            if (!socketed.isEmpty()) {
                slot.set(socketed);
                gemStack.shrink(1);
                player.playSound(SoundEvents.AMETHYST_BLOCK_BREAK, 1, 1.5F + 0.35F * (1 - 2 * player.getRandom().nextFloat()));
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean isFoil(ItemStack pStack) {
        UnsocketedGem inst = UnsocketedGem.of(pStack);
        return inst.isValid() && inst.isPerfect();
    }

    @Override
    public void fillItemCategory(CreativeModeTab group, BuildCreativeModeTabContentsEvent out) {
        GemRegistry.INSTANCE.getValues().stream().sorted(Comparator.comparing(Gem::getId)).forEach(gem -> {
            Arrays.stream(Purity.values()).forEach(purity -> {
                if (purity.isAtLeast(gem.getMinPurity())) {
                    ItemStack stack = gem.toStack(purity);
                    out.accept(stack);
                }
            });
        });
    }

    /**
     * Retrieves the underlying Gem instance of this gem stack.
     *
     * @param gem The gem stack
     * @returns A {@link DynamicHolder} targetting the gem, which may be unbound if the gem is missing or invalid.
     */
    public static DynamicHolder<Gem> getGem(ItemStack gem) {
        return gem.getOrDefault(Components.GEM, GemRegistry.INSTANCE.emptyHolder());
    }

    /**
     * Sets the ID of the gem stored in this gem stack.
     *
     * @param gemStack The gem stack
     * @param gem      The Gem to store
     */
    public static void setGem(ItemStack gemStack, Gem gem) {
        gemStack.set(Components.GEM, GemRegistry.INSTANCE.holder(gem));
    }

    public static Purity getPurity(ItemStack stack) {
        return stack.getOrDefault(Components.PURITY, Purity.CRACKED);
    }

    public static void setPurity(ItemStack stack, Purity purity) {
        stack.set(Components.PURITY, purity);
    }

    public static ItemStack createStack(Gem gem, Purity purity, int count) {
        ItemStack stack = gem.toStack(purity);
        stack.setCount(count);
        return stack;
    }

    public static ItemStack createStack(Gem gem, Purity purity) {
        return createStack(gem, purity, 1);
    }

}
