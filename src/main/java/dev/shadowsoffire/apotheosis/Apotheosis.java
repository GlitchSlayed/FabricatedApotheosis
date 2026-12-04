package dev.shadowsoffire.apotheosis;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import dev.shadowsoffire.apotheosis.adventure.AdventureModule;
import dev.shadowsoffire.apotheosis.attributes.AttributesModule;
import dev.shadowsoffire.apotheosis.config.ApotheosisConfig;
import dev.shadowsoffire.apotheosis.config.network.ApotheosisConfigPayload;
import dev.shadowsoffire.apotheosis.docs.DocsSupport;
import dev.shadowsoffire.apotheosis.enchanting.EnchantingModule;
import dev.shadowsoffire.apotheosis.integrations.IntegrationsModule;
import dev.shadowsoffire.apotheosis.placebo.PlaceboSupport;
import dev.shadowsoffire.apotheosis.platform.PlatformHelper;
import dev.shadowsoffire.apotheosis.spawners.SpawnersModule;
import dev.shadowsoffire.placebo.network.PayloadHelper;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.Identifier;

/**
 * Main entrypoint for the Fabricated Apotheosis ecosystem.
 */
public class Apotheosis implements ModInitializer {

    public static final String MODID = "apotheosis";
    public static final Logger LOGGER = LoggerFactory.getLogger("Apotheosis");

    @Override
    public void onInitialize() {
        LOGGER.info("Initializing Fabricated Apotheosis ecosystem on Minecraft 26.3 Fabric");

        // 1. Load server-authoritative configuration and client preferences
        ApotheosisConfig.load();

        // 2. Initialize networking and sync listeners
        PayloadTypeRegistry.clientboundPlay().register(ApotheosisConfigPayload.TYPE, ApotheosisConfigPayload.CODEC);
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            PayloadHelper.sendToPlayer(handler.player, new ApotheosisConfigPayload(ApotheosisConfig.getLocalServer()));
        });

        ServerLifecycleEvents.END_DATA_PACK_RELOAD.register((server, resources, success) -> {
            if (success && (!server.isDedicatedServer() || ApotheosisConfig.reloadServerConfig())) {
                ApotheosisConfig.broadcastServerConfig(server);
            }
        });

        // 3. Initialize platform abstraction
        PlatformHelper.init();

        // 4. Initialize Placebo compatibility utilities
        PlaceboSupport.init();

        // 4b. Ensure core Apoth registries and loot categories are bootstrapped
        Apoth.bootstrap();

        // 5. Initialize all approved modules unconditionally so registries, payloads, and attributes always exist
        AttributesModule.init();
        EnchantingModule.init();
        SpawnersModule.init();
        AdventureModule.init();

        // 6. Initialize optional integrations and documentation support
        IntegrationsModule.init();
        DocsSupport.init();

        LOGGER.info("Fabricated Apotheosis core initialization complete");
    }

    public static final boolean STAGES_LOADED = false;

    public static void debugLog(net.minecraft.core.BlockPos pos, String name) {
        if (AdventureConfig.worldGenDebug) {
            LOGGER.info("Generated {} at [{}, {}, {}]", name, pos.getX(), pos.getY(), pos.getZ());
        }
    }

    public static Identifier loc(String path) {
        return Identifier.fromNamespaceAndPath(MODID, path);
    }

    public static MutableComponent lang(String type, String path, Object... args) {
        return Component.translatable(langKey(type, path), args);
    }

    public static String langKey(String type, String path) {
        return type + "." + MODID + "." + path;
    }

    public static MutableComponent sysMessageHeader() {
        return Component.translatable("[%s] ", Component.literal("Apoth").withStyle(ChatFormatting.GOLD));
    }
}
