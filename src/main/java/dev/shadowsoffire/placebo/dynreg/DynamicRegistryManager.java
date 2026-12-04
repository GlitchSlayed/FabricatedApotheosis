package dev.shadowsoffire.placebo.dynreg;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import dev.shadowsoffire.placebo.network.PayloadHelper;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.resource.ResourceManagerHelper;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.packs.PackType;
import net.minecraft.util.DependencySorter;

/**
 * Coordinates dynamic registry registration, resource reload listener registration,
 * and server-to-client data synchronization.
 */
public class DynamicRegistryManager {

    private static final Logger LOGGER = LoggerFactory.getLogger("Placebo/DynRegManager");
    private static boolean INITIALIZED = false;

    public static synchronized void init() {
        if (INITIALIZED) return;
        INITIALIZED = true;

        // Register payloads for registry synchronization
        PayloadHelper.registerPayload(new DynRegPayloads.Start.Provider());
        PayloadHelper.registerPayload(new DynRegPayloads.Content.Provider());
        PayloadHelper.registerPayload(new DynRegPayloads.Tags.Provider());
        PayloadHelper.registerPayload(new DynRegPayloads.End.Provider());

        // Register dynamic tags loader
        ResourceManagerHelper.get(PackType.SERVER_DATA).registerReloadListener(dev.shadowsoffire.placebo.dynreg.tag.DynamicTagManager.INSTANCE);
        LOGGER.debug("Registered reload listener for dynamic registry tags");

        // Synchronize dynamic registries when a player joins the server
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> syncRegistries(handler.player));

        // Synchronize dynamic registries on datapack reload (/reload)
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents.SYNC_DATA_PACK_CONTENTS.register((player, joined) -> {
            if (!joined) {
                syncRegistries(player);
                dev.shadowsoffire.apothic_enchanting.table.EnchantmentInfoLoader.syncToPlayer(player);
            }
        });

        // Server stop cleanup to prevent memory leaks across sessions
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
            DynamicRegistry.getAllRegistries().forEach(reg -> reg.endSession(DynamicRegistry.ReloadType.SERVER));
            DynamicRegistry.clearActiveLookup();
            net.neoforged.neoforge.common.util.FakePlayerFactory.clear();
        });

        LOGGER.info("Dynamic registry manager initialized successfully");
    }

    private static void syncRegistries(ServerPlayer player) {
        var sorter = new DependencySorter<Identifier, DynamicRegistry<?>>();
        for (var registry : DynamicRegistry.getAllRegistries()) sorter.addEntry(registry.getId(), registry);
        sorter.orderByDependencies((id, registry) -> registry.syncToPlayer(player));
    }
}
