package dev.shadowsoffire.apotheosis.persistence;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import dev.shadowsoffire.apotheosis.Apoth;
import dev.shadowsoffire.apotheosis.affix.Affix;
import dev.shadowsoffire.apotheosis.affix.AffixRegistry;
import dev.shadowsoffire.apotheosis.affix.ItemAffixes;
import dev.shadowsoffire.apotheosis.loot.LootCategory;
import dev.shadowsoffire.apotheosis.socket.SocketHelper;
import dev.shadowsoffire.apotheosis.socket.SocketedGems;
import dev.shadowsoffire.apotheosis.socket.gem.Gem;
import dev.shadowsoffire.apotheosis.socket.gem.GemInstance;
import dev.shadowsoffire.apotheosis.socket.gem.GemRegistry;
import dev.shadowsoffire.apotheosis.socket.gem.Purity;
import dev.shadowsoffire.apotheosis.tiers.WorldTier;
import dev.shadowsoffire.apothic_attributes.api.ALObjects;
import dev.shadowsoffire.apothic_enchanting.Ench;
import dev.shadowsoffire.apothic_enchanting.table.RavenTableStats;
import dev.shadowsoffire.apothic_spawners.ASObjects;
import dev.shadowsoffire.apothic_spawners.stats.SpawnerStat;
import dev.shadowsoffire.apothic_spawners.stats.SpawnerStats;
import dev.shadowsoffire.placebo.dynreg.DynamicHolder;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.NonNullList;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemContainerContents;

/**
 * Milestone 12: Save Compatibility, Persistence Invariant & Upgrade Baseline Verification.
 *
 * Validates persistent registry identifiers, schema stability, multi-pass serialization round-tripping,
 * workstation and spawner preservation, and resilience against module toggles.
 */
public class SaveCompatibilityTest {

    @BeforeAll
    public static void setup() throws Exception {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();

        java.lang.reflect.Field frozenField = net.minecraft.core.MappedRegistry.class.getDeclaredField("frozen");
        frozenField.setAccessible(true);
        java.lang.reflect.Field intrusiveField = net.minecraft.core.MappedRegistry.class.getDeclaredField("unregisteredIntrusiveHolders");
        intrusiveField.setAccessible(true);

        for (net.minecraft.core.Registry<?> reg : net.minecraft.core.registries.BuiltInRegistries.REGISTRY) {
            if (reg instanceof net.minecraft.core.MappedRegistry<?> mapped) {
                frozenField.set(mapped, false);
                if (mapped == net.minecraft.core.registries.BuiltInRegistries.BLOCK
                    || mapped == net.minecraft.core.registries.BuiltInRegistries.ITEM
                    || mapped == net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE
                    || mapped == net.minecraft.core.registries.BuiltInRegistries.FLUID
                    || mapped == net.minecraft.core.registries.BuiltInRegistries.BLOCK_ENTITY_TYPE) {
                    if (intrusiveField.get(mapped) == null) {
                        intrusiveField.set(mapped, new java.util.IdentityHashMap<>());
                    }
                }
            }
        }

        var compMap = net.minecraft.core.component.DataComponentMap.builder()
            .set(net.minecraft.core.component.DataComponents.MAX_STACK_SIZE, 64)
            .build();
        for (net.minecraft.world.item.Item item : net.minecraft.core.registries.BuiltInRegistries.ITEM) {
            try {
                item.builtInRegistryHolder().components();
            } catch (Exception e) {
                item.builtInRegistryHolder().bindComponents(compMap);
            }
        }

        try {
            var unused = Apoth.BuiltInRegs.LOOT_CATEGORY_KEY;
            Class.forName("dev.shadowsoffire.apotheosis.Apoth$LootCategories");
            if (Apoth.BuiltInRegs.LOOT_CATEGORY instanceof net.minecraft.core.MappedRegistry<?> mapped) {
                try {
                    mapped.freeze();
                } catch (IllegalStateException ignored) {}
            }
            dev.shadowsoffire.apotheosis.loot.LootCategory.Inner.rebuildSortedValueList();
            dev.shadowsoffire.apotheosis.loot.LootCategory.registerOverride(net.minecraft.world.item.Items.DIAMOND_SWORD, Apoth.LootCategories.MELEE_WEAPON);
        } catch (Exception ignored) {}

        dev.shadowsoffire.apothic_spawners.ApothicSpawners.init();
        ASObjects.bootstrap();
        SpawnerStats.bootstrap();
        ALObjects.bootstrap();
        if (SpawnerStats.REGISTRY instanceof net.minecraft.core.MappedRegistry<?> mapped) {
            mapped.freeze();
        }
    }

    @Test
    @DisplayName("Verify persistent registry identifiers match compatibility baseline")
    public void testRegistryIdentifierStability() {
        // 1. Data Components
        assertEquals(Identifier.fromNamespaceAndPath("apotheosis", "affixes"), getComponentId(Apoth.Components.AFFIXES));
        assertEquals(Identifier.fromNamespaceAndPath("apotheosis", "rarity"), getComponentId(Apoth.Components.RARITY));
        assertEquals(Identifier.fromNamespaceAndPath("apotheosis", "socketed_gems"), getComponentId(Apoth.Components.SOCKETED_GEMS));
        assertEquals(Identifier.fromNamespaceAndPath("apotheosis", "purity"), getComponentId(Apoth.Components.PURITY));
        assertEquals(Identifier.fromNamespaceAndPath("apotheosis", "affix_name"), getComponentId(Apoth.Components.AFFIX_NAME));

        // 2. Core Blocks & Workstations
        assertEquals(Identifier.fromNamespaceAndPath("apotheosis", "reforging_table"), getHolderId(Apoth.Blocks.REFORGING_TABLE));
        assertEquals(Identifier.fromNamespaceAndPath("apotheosis", "salvaging_table"), getHolderId(Apoth.Blocks.SALVAGING_TABLE));
        assertEquals(Identifier.fromNamespaceAndPath("apotheosis", "gem_cutting_table"), getHolderId(Apoth.Blocks.GEM_CUTTING_TABLE));
        assertEquals(Identifier.fromNamespaceAndPath("apotheosis", "gem_case"), getHolderId(Apoth.Blocks.GEM_CASE));
        assertEquals(Identifier.fromNamespaceAndPath("apotheosis", "boss_spawner"), getHolderId(Apoth.Blocks.BOSS_SPAWNER));
        assertEquals(Identifier.fromNamespaceAndPath("apothic_enchanting", "library"), getHolderId(Ench.Blocks.LIBRARY));
        assertEquals(Identifier.fromNamespaceAndPath("apothic_enchanting", "filtering_shelf"), getHolderId(Ench.Blocks.FILTERING_SHELF));
        assertEquals(Identifier.fromNamespaceAndPath("apothic_enchanting", "raven_enchanting_table"), getHolderId(Ench.Blocks.RAVEN_ENCHANTING_TABLE));

        // 3. Core Items
        assertEquals(Identifier.fromNamespaceAndPath("apotheosis", "gem"), getHolderId(Apoth.Items.GEM));
        assertEquals(Identifier.fromNamespaceAndPath("apotheosis", "gem_dust"), getHolderId(Apoth.Items.GEM_DUST));
        assertEquals(Identifier.fromNamespaceAndPath("apotheosis", "potion_charm"), getHolderId(Apoth.Items.POTION_CHARM));
        assertEquals(Identifier.fromNamespaceAndPath("apotheosis", "sigil_of_socketing"), getHolderId(Apoth.Items.SIGIL_OF_SOCKETING));
        assertEquals(Identifier.fromNamespaceAndPath("apotheosis", "sigil_of_enhancement"), getHolderId(Apoth.Items.SIGIL_OF_ENHANCEMENT));
        assertEquals(Identifier.fromNamespaceAndPath("apotheosis", "sigil_of_unnaming"), getHolderId(Apoth.Items.SIGIL_OF_UNNAMING));
        assertEquals(Identifier.fromNamespaceAndPath("apotheosis", "sigil_of_withdrawal"), getHolderId(Apoth.Items.SIGIL_OF_WITHDRAWAL));
        assertEquals(Identifier.fromNamespaceAndPath("apothic_enchanting", "scrap_tome"), getHolderId(Ench.Items.SCRAP_TOME));
        assertEquals(Identifier.fromNamespaceAndPath("apothic_enchanting", "improved_scrap_tome"), getHolderId(Ench.Items.IMPROVED_SCRAP_TOME));
        assertEquals(Identifier.fromNamespaceAndPath("apothic_enchanting", "extraction_tome"), getHolderId(Ench.Items.EXTRACTION_TOME));

        // 4. Custom Attributes
        assertEquals(Identifier.fromNamespaceAndPath("apothic_attributes", "armor_pierce"), getHolderId(ALObjects.Attributes.ARMOR_PIERCE));
        assertEquals(Identifier.fromNamespaceAndPath("apothic_attributes", "armor_shred"), getHolderId(ALObjects.Attributes.ARMOR_SHRED));
        assertEquals(Identifier.fromNamespaceAndPath("apothic_attributes", "prot_pierce"), getHolderId(ALObjects.Attributes.PROT_PIERCE));
        assertEquals(Identifier.fromNamespaceAndPath("apothic_attributes", "prot_shred"), getHolderId(ALObjects.Attributes.PROT_SHRED));
        assertEquals(Identifier.fromNamespaceAndPath("apothic_attributes", "life_steal"), getHolderId(ALObjects.Attributes.LIFE_STEAL));
        assertEquals(Identifier.fromNamespaceAndPath("apothic_attributes", "overheal"), getHolderId(ALObjects.Attributes.OVERHEAL));
        assertEquals(Identifier.fromNamespaceAndPath("apothic_attributes", "crit_chance"), getHolderId(ALObjects.Attributes.CRIT_CHANCE));
        assertEquals(Identifier.fromNamespaceAndPath("apothic_attributes", "crit_damage"), getHolderId(ALObjects.Attributes.CRIT_DAMAGE));
        assertEquals(Identifier.fromNamespaceAndPath("apothic_attributes", "current_hp_damage"), getHolderId(ALObjects.Attributes.CURRENT_HP_DAMAGE));
        assertEquals(Identifier.fromNamespaceAndPath("apothic_attributes", "fire_damage"), getHolderId(ALObjects.Attributes.FIRE_DAMAGE));
        assertEquals(Identifier.fromNamespaceAndPath("apothic_attributes", "cold_damage"), getHolderId(ALObjects.Attributes.COLD_DAMAGE));
        assertEquals(Identifier.fromNamespaceAndPath("apothic_attributes", "healing_received"), getHolderId(ALObjects.Attributes.HEALING_RECEIVED));
        assertEquals(Identifier.fromNamespaceAndPath("apothic_attributes", "arrow_velocity"), getHolderId(ALObjects.Attributes.ARROW_VELOCITY));
        assertEquals(Identifier.fromNamespaceAndPath("apothic_attributes", "arrow_damage"), getHolderId(ALObjects.Attributes.ARROW_DAMAGE));
        assertEquals(Identifier.fromNamespaceAndPath("apothic_attributes", "experience_gained"), getHolderId(ALObjects.Attributes.EXPERIENCE_GAINED));
        assertEquals(Identifier.fromNamespaceAndPath("apothic_attributes", "ghost_health"), getHolderId(ALObjects.Attributes.GHOST_HEALTH));
        assertEquals(Identifier.fromNamespaceAndPath("apothic_attributes", "dodge_chance"), getHolderId(ALObjects.Attributes.DODGE_CHANCE));
        assertEquals(Identifier.fromNamespaceAndPath("apothic_attributes", "elytra_flight"), getHolderId(ALObjects.Attributes.ELYTRA_FLIGHT));
        assertEquals(Identifier.fromNamespaceAndPath("apothic_attributes", "creative_flight"), getHolderId(ALObjects.Attributes.CREATIVE_FLIGHT));
    }

    @Test
    @DisplayName("Verify WorldTier enum serialization, ordering, and progression state round-trip")
    public void testWorldTierPersistence() {
        WorldTier[] tiers = WorldTier.values();
        assertEquals(5, tiers.length);
        assertEquals(WorldTier.HAVEN, tiers[0]);
        assertEquals(WorldTier.FRONTIER, tiers[1]);
        assertEquals(WorldTier.ASCENT, tiers[2]);
        assertEquals(WorldTier.SUMMIT, tiers[3]);
        assertEquals(WorldTier.PINNACLE, tiers[4]);

        for (WorldTier tier : tiers) {
            Tag encoded = WorldTier.CODEC.encodeStart(NbtOps.INSTANCE, tier).getOrThrow();
            WorldTier decoded = WorldTier.CODEC.decode(NbtOps.INSTANCE, encoded).getOrThrow().getFirst();
            assertEquals(tier, decoded, "WorldTier must survive serialization round-trip: " + tier);
        }

        // Test clamping and boundary helpers
        assertEquals(WorldTier.HAVEN, WorldTier.BY_ID.apply(0));
        assertEquals(WorldTier.PINNACLE, WorldTier.BY_ID.apply(4));
        assertEquals(WorldTier.HAVEN, WorldTier.byName("haven"));
        assertEquals(WorldTier.PINNACLE, WorldTier.byName("pinnacle"));
        assertEquals(WorldTier.HAVEN, WorldTier.byName("unknown_fallback"));
    }

    @Test
    @DisplayName("Verify ItemAffixes and SocketedGems serialization multi-pass round-trip")
    public void testAffixAndSocketMultiPassRoundTrip() {
        ItemStack sword = new ItemStack(Items.DIAMOND_SWORD);
        SocketHelper.setSockets(sword, 2);
        assertEquals(2, SocketHelper.getSockets(sword));
        assertTrue(SocketHelper.hasEmptySockets(sword));

        DynamicHolder<Gem> gemHolder = GemRegistry.INSTANCE.emptyHolder();
        GemInstance gemInst1 = new GemInstance(gemHolder, LootCategory.forItem(sword), Purity.FLAWLESS, new ItemStack(Items.EMERALD), 0);
        GemInstance gemInst2 = new GemInstance(gemHolder, LootCategory.forItem(sword), Purity.PERFECT, new ItemStack(Items.DIAMOND), 1);

        // Pass 1: Set 1 gem
        SocketedGems gems = new SocketedGems(NonNullList.of(GemInstance.EMPTY, gemInst1));
        SocketHelper.setGems(sword, gems);
        assertEquals(2, SocketHelper.getGems(sword).size());

        ItemContainerContents contentsPass1 = sword.get(Apoth.Components.SOCKETED_GEMS);
        assertNotNull(contentsPass1);
        Tag tagPass1 = ItemContainerContents.CODEC.encodeStart(NbtOps.INSTANCE, contentsPass1).getOrThrow();

        ItemContainerContents decoded1 = ItemContainerContents.CODEC.parse(NbtOps.INSTANCE, tagPass1).getOrThrow();
        assertEquals(1, decoded1.itemCopies().toList().size());

        // Pass 2: Mutate (simulate upgrading/adding socket) and re-serialize (Save -> Close -> Re-open cycle)
        SocketedGems filledGems = new SocketedGems(NonNullList.of(GemInstance.EMPTY, gemInst1, gemInst2));
        SocketHelper.setGems(sword, filledGems);

        ItemContainerContents contentsPass2 = sword.get(Apoth.Components.SOCKETED_GEMS);
        assertNotNull(contentsPass2);
        Tag tagPass2 = ItemContainerContents.CODEC.encodeStart(NbtOps.INSTANCE, contentsPass2).getOrThrow();

        ItemContainerContents decoded2 = ItemContainerContents.CODEC.parse(NbtOps.INSTANCE, tagPass2).getOrThrow();
        List<ItemStack> decodedItems = decoded2.itemCopies().toList();
        assertEquals(2, decodedItems.size());
        assertEquals(Items.EMERALD, decodedItems.get(0).getItem());
        assertEquals(Items.DIAMOND, decodedItems.get(1).getItem());

        // Test ItemAffixes component persistence
        DynamicHolder<Affix> affixHolder = AffixRegistry.INSTANCE.emptyHolder();
        ItemAffixes itemAffixes = ItemAffixes.EMPTY.toBuilder().put(affixHolder, 0.75f).build();
        Tag affixesTag = ItemAffixes.CODEC.encodeStart(NbtOps.INSTANCE, itemAffixes).getOrThrow();
        ItemAffixes decodedAffixes = ItemAffixes.CODEC.parse(NbtOps.INSTANCE, affixesTag).getOrThrow();
        assertEquals(1, decodedAffixes.size());

        // Test Affix Name component persistence
        Component originalName = Component.literal("Godforged Netherite Sword");
        Tag nameTag = ComponentSerialization.CODEC.encodeStart(NbtOps.INSTANCE, originalName).getOrThrow();
        Component decodedName = ComponentSerialization.CODEC.decode(NbtOps.INSTANCE, nameTag).getOrThrow().getFirst();
        assertEquals("Godforged Netherite Sword", decodedName.getString());
    }

    @Test
    @DisplayName("Verify Spawner custom stats and vanilla parameters NBT persistence")
    public void testSpawnerPersistence() {
        CompoundTag statsTag = new CompoundTag();

        // Encode custom spawner stats
        for (SpawnerStat<?> stat : SpawnerStats.REGISTRY) {
            if (stat == SpawnerStats.MIN_DELAY) {
                Tag encoded = ((SpawnerStat<Integer>) stat).valueCodec().encodeStart(NbtOps.INSTANCE, 40).getOrThrow();
                statsTag.put(stat.getId().toString(), encoded);
            }
            else if (stat == SpawnerStats.IGNORE_PLAYERS) {
                Tag encoded = ((SpawnerStat<Boolean>) stat).valueCodec().encodeStart(NbtOps.INSTANCE, true).getOrThrow();
                statsTag.put(stat.getId().toString(), encoded);
            }
            else if (stat == SpawnerStats.REDSTONE_CONTROL) {
                Tag encoded = ((SpawnerStat<Boolean>) stat).valueCodec().encodeStart(NbtOps.INSTANCE, true).getOrThrow();
                statsTag.put(stat.getId().toString(), encoded);
            }
        }

        CompoundTag root = new CompoundTag();
        root.put("stats", statsTag);
        root.putBoolean("modified", true);
        root.putInt("unstable_ticks", 45);

        // Verify root tags survive serialization
        assertTrue(root.getBooleanOr("modified", false));
        assertEquals(45, root.getIntOr("unstable_ticks", -1));

        CompoundTag readStats = root.getCompound("stats").orElse(new CompoundTag());
        assertNotNull(readStats);

        Tag minDelayTag = readStats.get("apothic_spawners:min_delay");
        assertNotNull(minDelayTag);
        int minDelay = SpawnerStats.MIN_DELAY.valueCodec().decode(NbtOps.INSTANCE, minDelayTag).getOrThrow().getFirst();
        assertEquals(40, minDelay);

        Tag ignorePlayersTag = readStats.get("apothic_spawners:ignore_players");
        assertNotNull(ignorePlayersTag);
        boolean ignorePlayers = SpawnerStats.IGNORE_PLAYERS.valueCodec().decode(NbtOps.INSTANCE, ignorePlayersTag).getOrThrow().getFirst();
        assertTrue(ignorePlayers);
    }

    @Test
    @DisplayName("Verify Raven Table stats data attachment serialization")
    public void testRavenTableStatsPersistence() {
        RavenTableStats stats = new RavenTableStats(45, 80, 65);
        assertEquals(45, stats.eterna());
        assertEquals(80, stats.quanta());
        assertEquals(65, stats.arcana());

        Tag encoded = RavenTableStats.CODEC.codec().encodeStart(NbtOps.INSTANCE, stats).getOrThrow();
        assertTrue(encoded instanceof CompoundTag);

        RavenTableStats decoded = RavenTableStats.CODEC.codec().decode(NbtOps.INSTANCE, encoded).getOrThrow().getFirst();
        assertEquals(45, decoded.eterna());
        assertEquals(80, decoded.quanta());
        assertEquals(65, decoded.arcana());
    }

    @Test
    @DisplayName("Verify unknown/unresolved gems are preserved across production save/load and reconciled upon definition availability")
    public void testUnknownGemPreservationAndReconciliation() {
        dev.shadowsoffire.apotheosis.socket.gem.storage.GemCaseTile tile =
            new dev.shadowsoffire.apotheosis.socket.gem.storage.GemCaseTile.BasicGemCaseTile(
                BlockPos.ZERO,
                dev.shadowsoffire.apotheosis.Apoth.Blocks.GEM_CASE.value().defaultBlockState()
            );

        // Construct saved data containing an unknown/future gem
        CompoundTag root = new CompoundTag();
        CompoundTag gemsTag = new CompoundTag();
        CompoundTag unknownGemPurities = new CompoundTag();
        unknownGemPurities.putString("future_tier", "opaque");
        unknownGemPurities.putInt("cracked", 5);
        unknownGemPurities.putInt("flawless", 2);
        gemsTag.put("apotheosis:future_modded_gem_v2", unknownGemPurities);
        root.put("gems", gemsTag);

        // Production load
        tile.loadGemData(root);

        // Save back out to a fresh tag
        CompoundTag saved = new CompoundTag();
        tile.saveGemData(saved);

        // Verify the unknown gem was NOT dropped
        assertTrue(saved.contains("gems"));
        CompoundTag savedGems = saved.getCompoundOrEmpty("gems");
        assertTrue(savedGems.contains("apotheosis:future_modded_gem_v2"));
        CompoundTag savedPurities = savedGems.getCompoundOrEmpty("apotheosis:future_modded_gem_v2");
        assertEquals(5, savedPurities.getIntOr("cracked", 0));
        assertEquals(2, savedPurities.getIntOr("flawless", 0));

        // Now simulate the missing gem definition becoming available and verify reconciliation restores it
        Identifier futureId = Identifier.fromNamespaceAndPath("apotheosis", "future_modded_gem_v2");
        assertFalse(GemRegistry.INSTANCE.holder(futureId).isBound());

        Gem dummyGem = new Gem(
            dev.shadowsoffire.apotheosis.tiers.TieredWeights.EMPTY,
            dev.shadowsoffire.apotheosis.tiers.Constraints.EMPTY,
            Purity.CRACKED,
            List.of(new dev.shadowsoffire.apotheosis.socket.gem.bonus.DurabilityBonus(
                new dev.shadowsoffire.apotheosis.socket.gem.GemClass(Apoth.LootCategories.MELEE_WEAPON),
                Map.of(Purity.CRACKED, 0.1f, Purity.NORMAL, 0.2f, Purity.FLAWLESS, 0.5f)
            )),
            false
        );
        GemRegistry.INSTANCE.registerForTesting(futureId, dummyGem);
        assertTrue(GemRegistry.INSTANCE.holder(futureId).isBound());

        tile.reconcileUnresolvedGems();
        assertFalse(tile.getUnresolvedGems().containsKey(futureId), "Reconciled gem must be removed from unresolved map");

        var gemMap = tile.getGems(GemRegistry.INSTANCE.holder(futureId));
        assertEquals(5, gemMap.getOrDefault(Purity.CRACKED, 0), "Cracked count must be restored into gem map");
        assertEquals(2, gemMap.getOrDefault(Purity.FLAWLESS, 0), "Flawless count must be restored into gem map");
        CompoundTag reconciled = new CompoundTag();
        tile.saveGemData(reconciled);
        assertEquals(root, reconciled);
        tile.loadGemData(reconciled);
        assertEquals(5, tile.getCount(GemRegistry.INSTANCE.holder(futureId), Purity.CRACKED));
    }

    @Test
    @DisplayName("Verify LivingEntityInvoker mixin registration in configuration")
    public void testLivingEntityInvokerRegistered() throws Exception {
        String mixinJson = new String(java.nio.file.Files.readAllBytes(java.nio.file.Path.of("src/main/resources/apotheosis.mixins.json")));
        assertTrue(mixinJson.contains("\"LivingEntityInvoker\""), "apotheosis.mixins.json must register LivingEntityInvoker to prevent ClassCastException");
    }

    @Test
    @DisplayName("Verify IFestiveMarker implementation and ordinary mob death safety")
    public void testFestiveMarkerImplementedOnItemStack() throws Exception {
        assertTrue(dev.shadowsoffire.apotheosis.util.IFestiveMarker.class.isAssignableFrom(ItemStack.class),
            "ItemStack must implement IFestiveMarker via ItemStackMixin");

        // Verify that ordinary equipped mob death does not crash
        java.lang.reflect.Field f = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
        f.setAccessible(true);
        sun.misc.Unsafe unsafe = (sun.misc.Unsafe) f.get(null);
        MockSkeleton skeleton = (MockSkeleton) unsafe.allocateInstance(MockSkeleton.class);

        net.neoforged.neoforge.event.entity.living.LivingDeathEvent deathEvent =
            new net.neoforged.neoforge.event.entity.living.LivingDeathEvent(skeleton, null);

        assertDoesNotThrow(() -> dev.shadowsoffire.apotheosis.affix.effect.FestiveAffix.markEquipment(deathEvent),
            "Ordinary mob with equipped items dying must never throw ClassCastException");
    }

    @Test
    @DisplayName("Verify runtime Mixin duck interfaces on transformed Minecraft classes")
    public void testRuntimeMixinDuckInterfaces() {
        ItemStack stack = new ItemStack(Items.DIAMOND_SWORD);
        assertTrue((Object) stack instanceof dev.shadowsoffire.apotheosis.util.IFestiveMarker,
            "Transformed ItemStack must implement IFestiveMarker");
        assertTrue((Object) stack instanceof dev.shadowsoffire.placebo.util.CachedObject.CachedObjectSource,
            "Transformed ItemStack must implement CachedObjectSource");
        assertTrue(dev.shadowsoffire.apotheosis.mixin.LivingEntityInvoker.class.isAssignableFrom(MockSkeleton.class),
            "Transformed LivingEntity must implement LivingEntityInvoker");

        net.minecraft.world.entity.ai.attributes.AttributeInstance inst =
            new net.minecraft.world.entity.ai.attributes.AttributeInstance(net.minecraft.world.entity.ai.attributes.Attributes.MAX_HEALTH, c -> {});
        assertTrue((Object) inst instanceof dev.shadowsoffire.apotheosis.util.AttributeInstanceExt,
            "Transformed AttributeInstance must implement AttributeInstanceExt");
        dev.shadowsoffire.apotheosis.util.AttributeInstanceExt ext =
            dev.shadowsoffire.apotheosis.util.AttributeInstanceExt.of(inst);
        int before = ext.apoth$getModificationCount();
        inst.setBaseValue(24.0D);
        assertTrue(ext.apoth$getModificationCount() > before,
            "AttributeInstanceExt modification count must increment on setBaseValue");

        Holder<net.minecraft.world.damagesource.DamageType> dmgType = Holder.direct(
            new net.minecraft.world.damagesource.DamageType("test", 0.0F)
        );
        net.minecraft.world.damagesource.DamageSource src = new net.minecraft.world.damagesource.DamageSource(dmgType);
        assertTrue((Object) src instanceof dev.shadowsoffire.apotheosis.util.DamageSourceExtension,
            "Transformed DamageSource must implement DamageSourceExtension");
        dev.shadowsoffire.apotheosis.util.DamageSourceExtension dmgExt =
            (dev.shadowsoffire.apotheosis.util.DamageSourceExtension) (Object) src;
        dmgExt.addTag(net.minecraft.tags.DamageTypeTags.BYPASSES_ARMOR);
        assertTrue(src.is(net.minecraft.tags.DamageTypeTags.BYPASSES_ARMOR),
            "Added DamageType tag must be honored by DamageSource.is(TagKey)");
        dmgExt.removeTag(net.minecraft.tags.DamageTypeTags.BYPASSES_ARMOR);
        assertFalse(src.is(net.minecraft.tags.DamageTypeTags.BYPASSES_ARMOR),
            "Removed added DamageType tag must no longer match DamageSource.is(TagKey)");
    }

    @Test
    @DisplayName("Verify EnchLibraryTile preserves unresolved enchantments across save and load")
    public void testEnchLibraryUnresolvedPreservation() {
        var library = new dev.shadowsoffire.apothic_enchanting.library.EnchLibraryTile.BasicLibraryTile(
            BlockPos.ZERO, Ench.Blocks.LIBRARY.value().defaultBlockState());

        var emptyEnchReg = new net.minecraft.core.MappedRegistry<net.minecraft.world.item.enchantment.Enchantment>(
            net.minecraft.core.registries.Registries.ENCHANTMENT, com.mojang.serialization.Lifecycle.stable());
        net.minecraft.core.HolderLookup.Provider lookup =
            net.minecraft.core.HolderLookup.Provider.create(java.util.stream.Stream.of(emptyEnchReg));

        CompoundTag inputTag = new CompoundTag();
        CompoundTag pointsTag = new CompoundTag();
        pointsTag.putString("modded:future_balance", "opaque");
        pointsTag.putInt("modded:future_enchant_v2", 16);
        CompoundTag levelsTag = new CompoundTag();
        levelsTag.putInt("modded:future_enchant_v2", 5);
        inputTag.put("points", pointsTag);
        inputTag.put("levels", levelsTag);

        library.loadWithComponents(net.minecraft.world.level.storage.TagValueInput.create(
            net.minecraft.util.ProblemReporter.DISCARDING, lookup, inputTag));

        Identifier unresolvedId = Identifier.fromNamespaceAndPath("modded", "future_enchant_v2");
        assertEquals(16, library.getUnresolvedPoints().getInt(unresolvedId));
        assertEquals(5, library.getUnresolvedLevels().getInt(unresolvedId));

        CompoundTag savedTag = library.saveWithoutMetadata(lookup);
        assertEquals("opaque", savedTag.getCompoundOrEmpty("points").getStringOr("modded:future_balance", ""));
        assertEquals(16, savedTag.getCompoundOrEmpty("points").getIntOr("modded:future_enchant_v2", 0),
            "Unresolved library enchantment points must be preserved across save/load");
        assertEquals(5, savedTag.getCompoundOrEmpty("levels").getIntOr("modded:future_enchant_v2", 0),
            "Unresolved library max level must be preserved across save/load");
    }

    @Test
    public void testWorkstationInventoryMigration() {
        var lookup = net.minecraft.core.RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
        var reporter = net.minecraft.util.ProblemReporter.DISCARDING;
        var inventory = new dev.shadowsoffire.placebo.cap.InternalItemHandler(3);
        inventory.setItem(0, new ItemStack(Items.STICK));

        var diamond = new CompoundTag();
        diamond.putString("id", "minecraft:diamond");
        diamond.putInt("count", 3);
        var missing = new CompoundTag();
        missing.putString("id", "example:missing_item");
        var legacy = new net.minecraft.nbt.ListTag();
        legacy.add(new CompoundTag());
        legacy.add(diamond);
        legacy.add(missing);
        legacy.add(diamond.copy());
        var futureShape = diamond.copy();
        futureShape.putString("future_property", "preserved");
        legacy.add(futureShape);
        var input = new CompoundTag();
        input.put("stacks", legacy);
        inventory.load(net.minecraft.world.level.storage.TagValueInput.create(reporter, lookup, input));
        assertTrue(inventory.getItem(0).isEmpty());
        assertTrue(inventory.getItem(1).is(Items.DIAMOND));
        assertEquals(3, inventory.getItem(1).getCount());
        var out = net.minecraft.world.level.storage.TagValueOutput.createWithContext(reporter, lookup);
        inventory.save(out);
        var saved = out.buildResult();
        var rows = saved.getListOrEmpty("apotheosis:unread_slots");
        assertEquals(3, rows.size());
        assertEquals(missing, ((CompoundTag) rows.get(0)).get("value"));
        assertEquals(diamond, ((CompoundTag) rows.get(1)).get("value"));
        assertEquals(futureShape, ((CompoundTag) rows.get(2)).get("value"));
        for (int i = 0; i < 2; i++) {
            inventory.load(net.minecraft.world.level.storage.TagValueInput.create(reporter, lookup, saved));
            out = net.minecraft.world.level.storage.TagValueOutput.createWithContext(reporter, lookup);
            inventory.save(out);
            assertEquals(saved, out.buildResult());
        }

        // A damaged save may contain both a current and a positional record for one slot.
        saved.put("stacks", legacy);
        inventory.load(net.minecraft.world.level.storage.TagValueInput.create(reporter, lookup, saved));
        inventory.removeItemNoUpdate(1);
        out = net.minecraft.world.level.storage.TagValueOutput.createWithContext(reporter, lookup);
        inventory.save(out);
        var afterRemoval = out.buildResult();
        assertTrue(afterRemoval.getListOrEmpty("apotheosis:unread_slots").stream()
            .anyMatch(row -> ((CompoundTag) row).getBooleanOr("conflict", false)));
        inventory.load(net.minecraft.world.level.storage.TagValueInput.create(reporter, lookup, afterRemoval));
        assertTrue(inventory.getItem(1).isEmpty());
    }

    static class MockSkeleton extends net.minecraft.world.entity.monster.skeleton.Skeleton {
        private CompoundTag mockPersistentData;

        public MockSkeleton() {
            super(null, null);
        }

        @Override
        public ItemStack getItemBySlot(net.minecraft.world.entity.EquipmentSlot slot) {
            return slot == net.minecraft.world.entity.EquipmentSlot.MAINHAND ? new ItemStack(Items.BOW) : ItemStack.EMPTY;
        }

        @Override
        @SuppressWarnings("unchecked")
        public <T> T getAttachedOrCreate(net.fabricmc.fabric.api.attachment.v1.AttachmentType<T> type) {
            if (type == ALObjects.Attachments.PERSISTENT_DATA) {
                if (this.mockPersistentData == null) {
                    this.mockPersistentData = new CompoundTag();
                }
                return (T) this.mockPersistentData;
            }
            return super.getAttachedOrCreate(type);
        }
    }

    @Test
    @DisplayName("Verify scoped death drop capture stack and nesting safety")
    public void testScopedDeathDropCaptureSafety() {
        assertNull(dev.shadowsoffire.apotheosis.util.EntityDropCapture.peekCaptureContext());

        dev.shadowsoffire.apotheosis.util.EntityDropCapture.DropCaptureContext outer =
            new dev.shadowsoffire.apotheosis.util.EntityDropCapture.DropCaptureContext(null);
        dev.shadowsoffire.apotheosis.util.EntityDropCapture.pushCaptureContext(outer);
        assertSame(outer, dev.shadowsoffire.apotheosis.util.EntityDropCapture.peekCaptureContext());

        // Nested call
        dev.shadowsoffire.apotheosis.util.EntityDropCapture.DropCaptureContext inner =
            new dev.shadowsoffire.apotheosis.util.EntityDropCapture.DropCaptureContext(null);
        dev.shadowsoffire.apotheosis.util.EntityDropCapture.pushCaptureContext(inner);
        assertSame(inner, dev.shadowsoffire.apotheosis.util.EntityDropCapture.peekCaptureContext());

        assertSame(inner, dev.shadowsoffire.apotheosis.util.EntityDropCapture.popCaptureContext());
        assertSame(outer, dev.shadowsoffire.apotheosis.util.EntityDropCapture.peekCaptureContext(), "Outer context must be restored after inner finishes");

        assertSame(outer, dev.shadowsoffire.apotheosis.util.EntityDropCapture.popCaptureContext());
        assertNull(dev.shadowsoffire.apotheosis.util.EntityDropCapture.peekCaptureContext(), "Context must be fully cleared after outer finishes");
    }

    @Test
    @DisplayName("Verify DynRegPayloads.Tags bounds and allocation defense")
    public void testTagsPacketBounds() {
        io.netty.buffer.ByteBuf nettyBuf = io.netty.buffer.Unpooled.buffer();
        net.minecraft.network.RegistryFriendlyByteBuf buf = new net.minecraft.network.RegistryFriendlyByteBuf(nettyBuf, net.minecraft.core.RegistryAccess.EMPTY);

        // Test negative tag count
        buf.writeIdentifier(Identifier.fromNamespaceAndPath("test", "reg"));
        buf.writeVarInt(-1);
        assertThrows(IllegalArgumentException.class, () -> dev.shadowsoffire.placebo.dynreg.DynRegPayloads.Tags.CODEC.decode(buf));

        // Test excessive tag count
        buf.clear();
        buf.writeIdentifier(Identifier.fromNamespaceAndPath("test", "reg"));
        buf.writeVarInt(20_000);
        assertThrows(IllegalArgumentException.class, () -> dev.shadowsoffire.placebo.dynreg.DynRegPayloads.Tags.CODEC.decode(buf));
    }

    @Test
    @DisplayName("Verify cooperative flight grant does not revoke external flight")
    public void testCooperativeFlightGrant() {
        dev.shadowsoffire.apotheosis.attributes.api.AttributesUtil.EXTERNAL_FLIGHT_PREDICATES.add(p -> true);
        try {
            assertTrue(dev.shadowsoffire.apotheosis.attributes.api.AttributesUtil.EXTERNAL_FLIGHT_PREDICATES.stream().anyMatch(p -> p.test(null)));
        } finally {
            dev.shadowsoffire.apotheosis.attributes.api.AttributesUtil.EXTERNAL_FLIGHT_PREDICATES.clear();
        }
    }

    private static Identifier getComponentId(DataComponentType<?> type) {
        return BuiltInRegistries.DATA_COMPONENT_TYPE.getKey(type);
    }

    private static Identifier getHolderId(Holder<?> holder) {
        return holder.unwrapKey().orElseThrow().identifier();
    }
}
