package dev.shadowsoffire.apotheosis.client.config;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;

import dev.isxander.yacl3.api.ConfigCategory;
import dev.isxander.yacl3.api.ListOption;
import dev.isxander.yacl3.api.Option;
import dev.isxander.yacl3.api.OptionDescription;
import dev.isxander.yacl3.api.OptionFlag;
import dev.isxander.yacl3.api.OptionGroup;
import dev.isxander.yacl3.api.YetAnotherConfigLib;
import dev.isxander.yacl3.api.controller.BooleanControllerBuilder;
import dev.isxander.yacl3.api.controller.EnumControllerBuilder;
import dev.isxander.yacl3.api.controller.FloatSliderControllerBuilder;
import dev.isxander.yacl3.api.controller.IntegerSliderControllerBuilder;
import dev.isxander.yacl3.api.controller.StringControllerBuilder;
import dev.shadowsoffire.apotheosis.Apotheosis;
import dev.shadowsoffire.apotheosis.config.ApotheosisConfig;
import dev.shadowsoffire.apotheosis.config.ClientConfig;
import dev.shadowsoffire.apotheosis.config.ServerConfig;
import dev.shadowsoffire.placebo.util.Offset;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.AlertScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.world.item.CreativeModeTabs;

/**
 * Client-only configuration screen built with YetAnotherConfigLib (YACL).
 * <p>
 * Strictly segregated in the client source set. Automatically displays authoritative
 * server settings as read-only when connected to a remote multiplayer server, while
 * keeping client preferences fully editable.
 */
public class ApotheosisConfigScreen {

    private static final Component LIVE_IMPACT = text("impact.live").withStyle(ChatFormatting.DARK_AQUA);
    private static final Component RESTART_IMPACT = text("impact.restart").withStyle(ChatFormatting.RED);

    private static MutableComponent text(String key) {
        return Component.translatable("config.apotheosis." + key);
    }

    public static Screen create(Screen parent) {
        var minecraft = Minecraft.getInstance();
        boolean isRemote = minecraft.getConnection() != null && !minecraft.hasSingleplayerServer();
        ClientConfig client = ApotheosisConfig.copyClient();
        ServerConfig original = ApotheosisConfig.copyServer();
        ServerConfig server = ApotheosisConfig.copyServer(original);

        Component serverNotice = isRemote
            ? text("notice.remote").withStyle(ChatFormatting.YELLOW)
            : text("notice.local").withStyle(ChatFormatting.GREEN);

        var builder = YetAnotherConfigLib.createBuilder()
            .title(text("title"))
            .save(() -> {
                try {
                    if (!isRemote && (minecraft.getConnection() == null || minecraft.hasSingleplayerServer())) {
                        ApotheosisConfig.saveServerDraft(server, original);
                    }
                    ApotheosisConfig.saveClientDraft(client);
                    CreativeModeTabs.CACHED_PARAMETERS = null;
                } catch (IOException | RuntimeException ex) {
                    Apotheosis.LOGGER.error("Could not save settings", ex);
                    minecraft.schedule(() -> minecraft.gui.setScreen(new AlertScreen(
                        () -> minecraft.gui.setScreen(create(parent)), text("save_error"), Component.literal(ex.getMessage() == null ? ex.toString() : ex.getMessage()))));
                }
            })
            .category(buildClientCategory(client));
        if (isRemote && !ApotheosisConfig.isRemoteServer()) {
            return builder.category(ConfigCategory.createBuilder().name(text("notice.waiting")).build())
                .build().generateScreen(parent);
        }
        return builder
            .category(buildAdventureCategory(server, isRemote, serverNotice))
            .category(buildWorldgenCategory(server, isRemote, serverNotice))
            .category(buildSpawnersAndEnchantingCategory(server, isRemote, serverNotice))
            .category(buildAttributesCategory(server, isRemote, serverNotice))
            .category(buildModuleTogglesCategory(server, isRemote, serverNotice))
            .build()
            .generateScreen(parent);
    }

    private static ConfigCategory buildClientCategory(ClientConfig client) {
        ClientConfig defaults = new ClientConfig();

        OptionGroup visualsGroup = OptionGroup.createBuilder()
            .name(text("group.visuals"))
            .description(OptionDescription.of(text("group.visuals.desc")))
            .option(clientBool("option.boss_health_bar_glow",
                defaults.bossHealthBarGlow, () -> client.bossHealthBarGlow, v -> client.bossHealthBarGlow = v))
            .option(clientBool("option.sculk_shelf_particles",
                defaults.sculkShelfParticles, () -> client.sculkShelfParticles, v -> client.sculkShelfParticles = v))
            .option(clientInt("option.sculk_shelf_noise_chance",
                defaults.sculkShelfNoiseChance, () -> client.sculkShelfNoiseChance, v -> client.sculkShelfNoiseChance = v, 0, 32767, 1))
            .option(clientBool("option.enable_affix_item_effects",
                defaults.enableAffixItemEffects, () -> client.enableAffixItemEffects, v -> client.enableAffixItemEffects = v))
            .option(clientBool("option.display_attribute_deltas",
                defaults.displayAttributeDeltas, () -> client.displayAttributeDeltas, v -> client.displayAttributeDeltas = v))
            .option(clientBool("option.enable_potion_tooltips",
                defaults.enablePotionTooltips, () -> client.enablePotionTooltips, v -> client.enablePotionTooltips = v))
            .option(clientBool("option.show_enchanted_book_metadata",
                defaults.showEnchantedBookMetadata, () -> client.showEnchantedBookMetadata, v -> client.showEnchantedBookMetadata = v))
            .option(clientBool("option.enable_inline_ench_descs",
                defaults.enableInlineEnchDescs, () -> client.enableInlineEnchDescs, v -> client.enableInlineEnchDescs = v))
            .option(clientBool("option.detailed_spawner_tooltips",
                defaults.detailedSpawnerTooltips, () -> client.detailedSpawnerTooltips, v -> client.detailedSpawnerTooltips = v))
            .option(clientBool("option.enable_equipment_compare",
                defaults.enableEquipmentCompare, () -> client.enableEquipmentCompare, v -> client.enableEquipmentCompare = v))
            .option(clientBool("option.disable_quark_on_affix_items",
                defaults.disableQuarkOnAffixItems, () -> client.disableQuarkOnAffixItems, v -> client.disableQuarkOnAffixItems = v))
            .build();

        Option<Offset.AnchorPoint> anchorOpt = Option.<Offset.AnchorPoint>createBuilder()
            .name(text("option.anchor_opt"))
            .description(OptionDescription.of(
                text("option.anchor_opt.desc"),
                LIVE_IMPACT))
            .binding(Offset.AnchorPoint.TOP_RIGHT, client::getAnchorPoint, client::setAnchorPoint)
            .controller(opt -> EnumControllerBuilder.create(opt).enumClass(Offset.AnchorPoint.class)
                .formatValue(value -> text("anchor." + value.getSerializedName())))
            .build();

        OptionGroup attributesGuiGroup = OptionGroup.createBuilder()
            .name(text("group.attributes_gui"))
            .description(OptionDescription.of(text("group.attributes_gui.desc")))
            .option(clientBool("option.enable_attributes_gui",
                defaults.enableAttributesGui, () -> client.enableAttributesGui, v -> client.enableAttributesGui = v))
            .option(anchorOpt)
            .option(clientInt("option.attributes_gui_offset_x",
                defaults.attributesGuiOffsetX, () -> client.attributesGuiOffsetX, v -> client.attributesGuiOffsetX = v, -1000, 1000, 1))
            .option(clientInt("option.attributes_gui_offset_y",
                defaults.attributesGuiOffsetY, () -> client.attributesGuiOffsetY, v -> client.attributesGuiOffsetY = v, -1000, 1000, 1))
            .build();

        ListOption<String> hiddenAttributesList = ListOption.<String>createBuilder()
            .name(text("option.hidden_attributes_list"))
            .description(OptionDescription.of(
                text("option.hidden_attributes_list.desc"),
                LIVE_IMPACT))
            .binding(List.copyOf(defaults.hiddenAttributes),
                () -> new ArrayList<>(client.hiddenAttributes),
                val -> client.hiddenAttributes = new ArrayList<>(val))
            .controller(StringControllerBuilder::create)
            .initial("")
            .collapsed(true)
            .build();

        return ConfigCategory.createBuilder()
            .name(text("category.client"))
            .tooltip(text("category.client.desc"))
            .group(visualsGroup)
            .group(attributesGuiGroup)
            .group(hiddenAttributesList)
            .build();
    }

    private static ConfigCategory buildAdventureCategory(ServerConfig server, boolean isRemote, Component notice) {
        ServerConfig defaults = new ServerConfig();
        boolean editable = !isRemote;

        OptionGroup bossesGroup = OptionGroup.createBuilder()
            .name(text("group.bosses"))
            .description(OptionDescription.of(text("group.bosses.desc")))
            .option(serverInt("option.boss_spawn_cooldown",
                defaults.bossSpawnCooldown, () -> server.bossSpawnCooldown, v -> server.bossSpawnCooldown = v, 0, 720000, 100, editable, notice))
            .option(serverFloat("option.boss_announce_range",
                defaults.bossAnnounceRange, () -> server.bossAnnounceRange, v -> server.bossAnnounceRange = v, 0.0F, 1024.0F, 4.0F, editable, notice))
            .option(serverBool("option.boss_glow_on_spawn",
                defaults.bossGlowOnSpawn, () -> server.bossGlowOnSpawn, v -> server.bossGlowOnSpawn = v, editable, notice))
            .option(serverBool("option.boss_auto_aggro",
                defaults.bossAutoAggro, () -> server.bossAutoAggro, v -> server.bossAutoAggro = v, editable, notice))
            .option(serverBool("option.curse_boss_items",
                defaults.curseBossItems, () -> server.curseBossItems, v -> server.curseBossItems = v, editable, notice))
            .option(serverInt("option.golem_boss_despawn_ticks",
                defaults.golemBossDespawnTicks, () -> server.golemBossDespawnTicks, v -> server.golemBossDespawnTicks = v, 200, 720000, 200, editable, notice))
            .option(serverBool("option.apply_world_tier_to_end_and_wither",
                defaults.applyWorldTierToEndAndWither, () -> server.applyWorldTierToEndAndWither, v -> server.applyWorldTierToEndAndWither = v, editable, notice))
            .option(serverBool("option.enable_skeleton_crossbows",
                defaults.enableSkeletonCrossbows, () -> server.enableSkeletonCrossbows, v -> server.enableSkeletonCrossbows = v, editable, notice))
            .build();

        OptionGroup affixesGroup = OptionGroup.createBuilder()
            .name(text("group.affixes"))
            .description(OptionDescription.of(text("group.affixes.desc")))
            .option(serverBool("option.cleave_hits_players",
                defaults.cleaveHitsPlayers, () -> server.cleaveHitsPlayers, v -> server.cleaveHitsPlayers = v, editable, notice))
            .option(serverString("option.torch_item",
                defaults.torchItem, () -> server.torchItem, v -> server.torchItem = v, editable, notice))
            .option(serverBool("option.enable_gem_smashing",
                defaults.enableGemSmashing, () -> server.enableGemSmashing, v -> server.enableGemSmashing = v, editable, notice))
            .build();

        OptionGroup augmentingGroup = OptionGroup.createBuilder()
            .name(text("group.augmenting"))
            .description(OptionDescription.of(text("group.augmenting.desc")))
            .option(serverInt("option.upgrade_sigil_cost",
                defaults.upgradeSigilCost, () -> server.upgradeSigilCost, v -> server.upgradeSigilCost = v, 0, 64, 1, editable, notice))
            .option(serverInt("option.upgrade_level_cost",
                defaults.upgradeLevelCost, () -> server.upgradeLevelCost, v -> server.upgradeLevelCost = v, 0, 65536, 5, editable, notice))
            .option(serverInt("option.reroll_sigil_cost",
                defaults.rerollSigilCost, () -> server.rerollSigilCost, v -> server.rerollSigilCost = v, 0, 64, 1, editable, notice))
            .option(serverInt("option.reroll_level_cost",
                defaults.rerollLevelCost, () -> server.rerollLevelCost, v -> server.rerollLevelCost = v, 0, 65536, 5, editable, notice))
            .build();

        OptionGroup qolGroup = OptionGroup.createBuilder()
            .name(text("group.qol"))
            .description(OptionDescription.of(text("group.qol.desc")))
            .option(serverBool("option.enable_manual_world_tier_changes",
                defaults.enableManualWorldTierChanges, () -> server.enableManualWorldTierChanges, v -> server.enableManualWorldTierChanges = v, editable, notice))
            .option(serverBool("option.enable_item_linking",
                defaults.enableItemLinking, () -> server.enableItemLinking, v -> server.enableItemLinking = v, editable, notice))
            .option(serverInt("option.item_linking_cooldown",
                defaults.itemLinkingCooldown, () -> server.itemLinkingCooldown, v -> server.itemLinkingCooldown = v, 0, 65536, 10, editable, notice))
            .build();

        return ConfigCategory.createBuilder()
            .name(text("category.adventure"))
            .tooltip(text("category.adventure.desc"))
            .group(bossesGroup)
            .group(affixesGroup)
            .group(augmentingGroup)
            .group(qolGroup)
            .build();
    }

    private static ConfigCategory buildWorldgenCategory(ServerConfig server, boolean isRemote, Component notice) {
        ServerConfig defaults = new ServerConfig();
        boolean editable = !isRemote;

        OptionGroup worldgenGroup = OptionGroup.createBuilder()
            .name(text("group.worldgen"))
            .description(OptionDescription.of(text("group.worldgen.desc")))
            .option(serverFloat("option.spawner_value_chance",
                defaults.spawnerValueChance, () -> server.spawnerValueChance, v -> server.spawnerValueChance = v, 0.0F, 1.0F, 0.01F, editable, notice))
            .option(serverBool("option.world_gen_debug",
                defaults.worldGenDebug, () -> server.worldGenDebug, v -> server.worldGenDebug = v, editable, notice))
            .build();

        OptionGroup wandererGroup = OptionGroup.createBuilder()
            .name(text("group.wanderer"))
            .description(OptionDescription.of(text("group.wanderer.desc")))
            .option(serverBool("option.underground_trader",
                defaults.undergroundTrader, () -> server.undergroundTrader, v -> server.undergroundTrader = v, editable, notice))
            .option(serverInt("option.wanderer_max_chance",
                defaults.wandererMaxChance, () -> server.wandererMaxChance, v -> server.wandererMaxChance = v, 1, 100, 1, editable, notice))
            .option(serverInt("option.wanderer_rng_roll",
                defaults.wandererRngRoll, () -> server.wandererRngRoll, v -> server.wandererRngRoll = v, 1, 100, 1, editable, notice))
            .option(serverInt("option.wanderer_despawn_delay",
                defaults.wandererDespawnDelay, () -> server.wandererDespawnDelay, v -> server.wandererDespawnDelay = v, 1200, 240000, 400, editable, notice))
            .build();

        ListOption<String> dimensionWhitelist = ListOption.<String>createBuilder()
            .name(text("option.dimension_whitelist"))
            .description(OptionDescription.of(
                text("option.dimension_whitelist.desc"),
                notice,
                LIVE_IMPACT))
            .binding(List.copyOf(defaults.generationDimensionWhitelist),
                () -> new ArrayList<>(server.generationDimensionWhitelist),
                val -> server.generationDimensionWhitelist = new ArrayList<>(val))
            .controller(StringControllerBuilder::create)
            .initial("minecraft:overworld")
            .available(editable)
            .collapsed(false)
            .build();

        return ConfigCategory.createBuilder()
            .name(text("category.worldgen"))
            .tooltip(text("category.worldgen.desc"))
            .group(worldgenGroup)
            .group(wandererGroup)
            .group(dimensionWhitelist)
            .build();
    }

    private static ConfigCategory buildSpawnersAndEnchantingCategory(ServerConfig server, boolean isRemote, Component notice) {
        ServerConfig defaults = new ServerConfig();
        boolean editable = !isRemote;

        OptionGroup spawnersGroup = OptionGroup.createBuilder()
            .name(text("group.spawners"))
            .description(OptionDescription.of(text("group.spawners.desc")))
            .option(serverInt("option.spawner_silk_level",
                defaults.spawnerSilkLevel, () -> server.spawnerSilkLevel, v -> server.spawnerSilkLevel = v, -1, 127, 1, editable, notice))
            .option(serverInt("option.spawner_silk_damage",
                defaults.spawnerSilkDamage, () -> server.spawnerSilkDamage, v -> server.spawnerSilkDamage = v, 0, 100000, 1, editable, notice))
            .option(serverBool("option.spawners_drop_empty",
                defaults.spawnersDropEmpty, () -> server.spawnersDropEmpty, v -> server.spawnersDropEmpty = v, editable, notice))
            .option(serverInt("option.entity_despawn_delay",
                defaults.entityDespawnDelay, () -> server.entityDespawnDelay, v -> server.entityDespawnDelay = v, 0, 24000, 100, editable, notice))
            .option(serverBool("option.spawner_redstone_control",
                defaults.spawnerRedstoneControl, () -> server.spawnerRedstoneControl, v -> server.spawnerRedstoneControl = v, editable, notice))
            .option(serverInt("option.min_spawn_delay_limit",
                defaults.minSpawnDelayLimit, () -> server.minSpawnDelayLimit, v -> server.minSpawnDelayLimit = v, 0, 100000, 1, editable, notice))
            .option(serverInt("option.max_spawn_delay_limit",
                defaults.maxSpawnDelayLimit, () -> server.maxSpawnDelayLimit, v -> server.maxSpawnDelayLimit = v, 20, 100000, 1, editable, notice))
            .option(serverInt("option.spawner_instability_duration_ticks",
                defaults.spawnerInstabilityDurationTicks, () -> server.spawnerInstabilityDurationTicks, v -> server.spawnerInstabilityDurationTicks = v, 10, 1200, 10, editable, notice))
            .option(serverFloat("option.spawner_instability_explosion_radius",
                defaults.spawnerInstabilityExplosionRadius, () -> server.spawnerInstabilityExplosionRadius, v -> server.spawnerInstabilityExplosionRadius = v, 0.0F, 32.0F, 0.5F, editable, notice))
            .option(serverInt("option.spawner_unstable_mob_count",
                defaults.spawnerUnstableMobCount, () -> server.spawnerUnstableMobCount, v -> server.spawnerUnstableMobCount = v, 0, 64, 1, editable, notice))
            .option(serverFloat("option.capturing_drop_chance_per_level",
                defaults.capturingDropChancePerLevel, () -> server.capturingDropChancePerLevel, v -> server.capturingDropChancePerLevel = v, 0.0F, 1.0F, 0.001F, editable, notice))
            .build();

        OptionGroup enchantingGroup = OptionGroup.createBuilder()
            .name(text("group.enchanting"))
            .description(OptionDescription.of(text("group.enchanting.desc")))
            .option(serverInt("option.max_enchantment_level_limit",
                defaults.maxEnchantmentLevelLimit, () -> server.maxEnchantmentLevelLimit, v -> server.maxEnchantmentLevelLimit = v, 1, 255, 1, editable, notice))
            .option(serverInt("option.max_bookshelf_range",
                defaults.maxBookshelfRange, () -> server.maxBookshelfRange, v -> server.maxBookshelfRange = v, 1, 5, 1, editable, notice))
            .option(serverInt("option.prismatic_web_cost",
                defaults.prismaticWebCost, () -> server.prismaticWebCost, v -> server.prismaticWebCost = v, 0, 255, 1, editable, notice))
            .option(serverInt("option.anvil_repair_xp_cost",
                defaults.anvilRepairXpCost, () -> server.anvilRepairXpCost, v -> server.anvilRepairXpCost = v, 0, 255, 1, editable, notice))
            .option(serverBool("option.allow_trident_combat_enchantments",
                defaults.allowTridentCombatEnchantments, () -> server.allowTridentCombatEnchantments, v -> server.allowTridentCombatEnchantments = v, editable, notice))
            .option(serverInt("option.chainsaw_breaks_per_tick",
                defaults.chainsawBreaksPerTick, () -> server.chainsawBreaksPerTick, v -> server.chainsawBreaksPerTick = v, 1, 64, 1, editable, notice))
            .build();

        return ConfigCategory.createBuilder()
            .name(text("category.spawners_and_enchanting"))
            .tooltip(text("category.spawners_and_enchanting.desc"))
            .group(spawnersGroup)
            .group(enchantingGroup)
            .build();
    }

    private static ConfigCategory buildAttributesCategory(ServerConfig server, boolean isRemote, Component notice) {
        ServerConfig defaults = new ServerConfig();
        boolean editable = !isRemote;

        OptionGroup defenseGroup = OptionGroup.createBuilder()
            .name(text("group.defense"))
            .description(OptionDescription.of(text("group.defense.desc")))
            .option(serverString("option.protection_formula",
                defaults.protectionFormula, () -> server.protectionFormula, v -> server.protectionFormula = v, editable, notice))
            .option(serverString("option.armor_a_formula",
                defaults.armorAFormula, () -> server.armorAFormula, v -> server.armorAFormula = v, editable, notice))
            .option(serverString("option.armor_formula",
                defaults.armorFormula, () -> server.armorFormula, v -> server.armorFormula = v, editable, notice))
            .option(serverString("option.toughness_formula",
                defaults.toughnessFormula, () -> server.toughnessFormula, v -> server.toughnessFormula = v, editable, notice))
            .option(serverFloat("option.negative_armor_factor",
                defaults.negativeArmorFactor, () -> server.negativeArmorFactor, v -> server.negativeArmorFactor = v, 0.0F, 1.0F, 0.005F, editable, notice))
            .option(serverFloat("option.protection_factor_per_point",
                defaults.protectionFactorPerPoint, () -> server.protectionFactorPerPoint, v -> server.protectionFactorPerPoint = v, 0.001F, 0.20F, 0.001F, editable, notice))
            .option(serverFloat("option.protection_max_cap",
                defaults.protectionMaxCap, () -> server.protectionMaxCap, v -> server.protectionMaxCap = v, 0.0F, 0.99F, 0.01F, editable, notice))
            .option(serverFloat("option.toughness_bypass_resist_per_point",
                defaults.toughnessBypassResistPerPoint, () -> server.toughnessBypassResistPerPoint, v -> server.toughnessBypassResistPerPoint = v, 0.0F, 0.20F, 0.005F, editable, notice))
            .option(serverFloat("option.toughness_max_bypass_resist",
                defaults.toughnessMaxBypassResist, () -> server.toughnessMaxBypassResist, v -> server.toughnessMaxBypassResist = v, 0.0F, 1.0F, 0.01F, editable, notice))
            .build();

        OptionGroup offenseAndXpGroup = OptionGroup.createBuilder()
            .name(text("group.offense_and_xp"))
            .description(OptionDescription.of(text("group.offense_and_xp.desc")))
            .option(serverFloat("option.crit_damage_modifier_cap",
                defaults.critDamageModifierCap, () -> server.critDamageModifierCap, v -> server.critDamageModifierCap = v, 1.0F, 100.0F, 0.5F, editable, notice))
            .option(serverFloat("option.multicrit_degradation_factor",
                defaults.multicritDegradationFactor, () -> server.multicritDegradationFactor, v -> server.multicritDegradationFactor = v, 0.10F, 1.0F, 0.01F, editable, notice))
            .option(serverFloat("option.overheal_max_absorption_ratio",
                defaults.overhealMaxAbsorptionRatio, () -> server.overhealMaxAbsorptionRatio, v -> server.overhealMaxAbsorptionRatio = v, 0.0F, 5.0F, 0.05F, editable, notice))
            .option(serverFloat("option.knowledge_multiplier",
                defaults.knowledgeMultiplier, () -> server.knowledgeMultiplier, v -> server.knowledgeMultiplier = v, 1.0F, 1024.0F, 0.5F, editable, notice))
            .build();

        return ConfigCategory.createBuilder()
            .name(text("category.attributes"))
            .tooltip(text("category.attributes.desc"))
            .group(defenseGroup)
            .group(offenseAndXpGroup)
            .build();
    }

    private static ConfigCategory buildModuleTogglesCategory(ServerConfig server, boolean isRemote, Component notice) {
        ServerConfig defaults = new ServerConfig();
        boolean editable = !isRemote;

        return ConfigCategory.createBuilder()
            .name(text("category.module_toggles"))
            .tooltip(text("category.module_toggles.desc"))
            .option(moduleToggle("option.enable_spawners",
                defaults.enableSpawners, () -> server.enableSpawners, v -> server.enableSpawners = v, editable, notice))
            .option(moduleToggle("option.enable_attributes",
                defaults.enableAttributes, () -> server.enableAttributes, v -> server.enableAttributes = v, editable, notice))
            .option(moduleToggle("option.enable_enchanting",
                defaults.enableEnchanting, () -> server.enableEnchanting, v -> server.enableEnchanting = v, editable, notice))
            .option(moduleToggle("option.enable_adventure",
                defaults.enableAdventure, () -> server.enableAdventure, v -> server.enableAdventure = v, editable, notice))
            .build();
    }

    private static Option<Boolean> clientBool(String key, boolean def, Supplier<Boolean> get, Consumer<Boolean> set) {
        return Option.<Boolean>createBuilder()
            .name(text(key))
            .description(OptionDescription.of(text(key + ".desc"), LIVE_IMPACT))
            .binding(def, get, set)
            .controller(BooleanControllerBuilder::create)
            .build();
    }

    private static Option<Integer> clientInt(String key, int def, Supplier<Integer> get, Consumer<Integer> set, int min, int max, int step) {
        return Option.<Integer>createBuilder()
            .name(text(key))
            .description(OptionDescription.of(text(key + ".desc"), LIVE_IMPACT))
            .binding(def, get, set)
            .controller(opt -> IntegerSliderControllerBuilder.create(opt).range(min, max).step(step))
            .build();
    }

    private static Option<Boolean> serverBool(String key, boolean def, Supplier<Boolean> get, Consumer<Boolean> set, boolean editable, Component notice) {
        return Option.<Boolean>createBuilder()
            .name(text(key))
            .description(OptionDescription.of(text(key + ".desc"), notice, LIVE_IMPACT))
            .binding(def, get, set)
            .controller(BooleanControllerBuilder::create)
            .available(editable)
            .build();
    }

    private static Option<Integer> serverInt(String key, int def, Supplier<Integer> get, Consumer<Integer> set, int min, int max, int step, boolean editable, Component notice) {
        return Option.<Integer>createBuilder()
            .name(text(key))
            .description(OptionDescription.of(text(key + ".desc"), notice, LIVE_IMPACT))
            .binding(def, get, set)
            .controller(opt -> IntegerSliderControllerBuilder.create(opt).range(min, max).step(step))
            .available(editable)
            .build();
    }

    private static Option<Float> serverFloat(String key, float def, Supplier<Float> get, Consumer<Float> set, float min, float max, float step, boolean editable, Component notice) {
        return Option.<Float>createBuilder()
            .name(text(key))
            .description(OptionDescription.of(text(key + ".desc"), notice, LIVE_IMPACT))
            .binding(def, get, set)
            .controller(opt -> FloatSliderControllerBuilder.create(opt).range(min, max).step(step))
            .available(editable)
            .build();
    }

    private static Option<String> serverString(String key, String def, Supplier<String> get, Consumer<String> set, boolean editable, Component notice) {
        return Option.<String>createBuilder()
            .name(text(key))
            .description(OptionDescription.of(text(key + ".desc"), notice, LIVE_IMPACT))
            .binding(def, get, set)
            .controller(StringControllerBuilder::create)
            .available(editable)
            .build();
    }

    private static Option<Boolean> moduleToggle(String key, boolean def, Supplier<Boolean> get, Consumer<Boolean> set, boolean editable, Component notice) {
        return Option.<Boolean>createBuilder()
            .name(text(key))
            .description(OptionDescription.of(text(key + ".desc"), notice, RESTART_IMPACT))
            .binding(def, get, set)
            .controller(BooleanControllerBuilder::create)
            .flag(OptionFlag.GAME_RESTART)
            .available(editable)
            .build();
    }
}
