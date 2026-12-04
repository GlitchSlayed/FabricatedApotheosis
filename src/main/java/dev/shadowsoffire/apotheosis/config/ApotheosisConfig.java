package dev.shadowsoffire.apotheosis.config;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CompletionException;

import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.Strictness;

import dev.shadowsoffire.apotheosis.AdventureConfig;
import dev.shadowsoffire.apotheosis.config.network.ApotheosisConfigPayload;
import dev.shadowsoffire.placebo.network.PayloadHelper;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.server.MinecraftServer;
import net.neoforged.neoforge.server.ServerLifecycleHooks;

/**
 * Master configuration manager for Fabricated Apotheosis.
 * <p>
 * Separates server gameplay rules from client preferences, guarantees atomic file
 * persistence, provides schema versioning and legacy migration, and coordinates
 * remote server-authoritative synchronization with clean disconnect clearing.
 * <p>
 * Dedicated-server safe: contains zero client or UI classes.
 */
public class ApotheosisConfig {

    private static final Logger LOGGER = LoggerFactory.getLogger("Apotheosis/Config");
    private static final Gson GSON = new GsonBuilder().setStrictness(Strictness.STRICT).setPrettyPrinting().create();

    private static Path configDir = resolveConfigDir();

    private static Path resolveConfigDir() {
        try {
            if (FabricLoader.getInstance() != null) {
                Path dir = FabricLoader.getInstance().getConfigDir();
                if (dir != null) {
                    return dir;
                }
            }
        } catch (Throwable ignored) {}
        return Path.of("config");
    }

    public static void setConfigDir(Path dir) {
        configDir = dir;
    }

    public static Path getConfigDir() {
        return configDir;
    }

    public static File getServerFile() {
        return configDir.resolve("apotheosis.json").toFile();
    }

    public static File getClientFile() {
        return configDir.resolve("apotheosis-client.json").toFile();
    }

    public static File getLegacyDir() {
        return configDir.resolve("apotheosis").toFile();
    }

    private static volatile ServerConfig localServerConfig = new ServerConfig();
    private static volatile ClientConfig clientConfig = new ClientConfig();

    @Nullable
    private static volatile ServerConfig remoteServerConfig = null;

    /**
     * Gets the active authoritative gameplay configuration.
     * When connected to a remote server, returns the synced remote configuration;
     * otherwise returns the local server configuration.
     */
    public static ServerConfig getServer() {
        if (!isRemoteServer()) {
            return localServerConfig;
        }
        ServerConfig remote = remoteServerConfig;
        return remote != null ? remote : localServerConfig;
    }

    /**
     * Gets the local server configuration file instance (editable on main menu / singleplayer).
     */
    public static ServerConfig getLocalServer() {
        return localServerConfig;
    }

    /**
     * Gets the local client preferences configuration instance.
     */
    public static ClientConfig getClient() {
        return clientConfig;
    }

    /**
     * Returns true if currently connected to a remote server with authoritative settings.
     */
    public static boolean isRemoteServer() {
        if (remoteServerConfig == null) {
            return false;
        }
        if (ServerLifecycleHooks.isIntegratedServerRunning()) {
            return false;
        }
        return true;
    }

    /**
     * Sets the remote server gameplay configuration received over the network.
     */
    public static void setRemoteServerConfig(ServerConfig config) {
        if (ServerLifecycleHooks.isIntegratedServerRunning()) {
            remoteServerConfig = null;
            return;
        }
        config.validate();
        remoteServerConfig = config;
        syncModuleConfigs();
        LOGGER.info("Applied authoritative server configuration received from remote server.");
    }

    /**
     * Clears any remote server configuration upon disconnect, restoring local settings.
     */
    public static void clearRemoteServerConfig() {
        if (remoteServerConfig != null) {
            remoteServerConfig = null;
            syncModuleConfigs();
            LOGGER.info("Cleared remote server configuration; restored local configuration.");
        }
    }

    /**
     * Loads both server gameplay config and client preferences from disk, performing
     * atomic validation, schema migrations, and legacy .cfg conversions.
     */
    public static void load() {
        ServerConfig firstServer = new ServerConfig();
        ClientConfig firstClient = new ClientConfig();
        if (Files.notExists(getServerFile().toPath()) || Files.notExists(getClientFile().toPath())) {
            ConfigMigration.migrateLegacyCfg(getLegacyDir(), firstServer, firstClient);
        }
        loadServerConfig(firstServer);
        loadClientConfig(firstClient);
        syncModuleConfigs();
    }

    public static void syncModuleConfigs() {
        dev.shadowsoffire.apothic_spawners.ASConfig.load();
        ServerConfig s = getServer();
        if (s != null) {
            AdventureConfig.bossSpawnCooldown = s.bossSpawnCooldown;
            AdventureConfig.bossGlowOnSpawn = s.bossGlowOnSpawn;
            AdventureConfig.bossAnnounceRange = s.bossAnnounceRange;
            AdventureConfig.bossAutoAggro = s.bossAutoAggro;
            AdventureConfig.curseBossItems = s.curseBossItems;
            AdventureConfig.undergroundTrader = s.undergroundTrader;
            AdventureConfig.spawnerValueChance = s.spawnerValueChance;
            AdventureConfig.worldGenDebug = s.worldGenDebug;
            AdventureConfig.cleaveHitsPlayers = s.cleaveHitsPlayers;
            AdventureConfig.resolveTorchItem(s.torchItem);
            AdventureConfig.upgradeSigilCost = s.upgradeSigilCost;
            AdventureConfig.upgradeLevelCost = s.upgradeLevelCost;
            AdventureConfig.rerollSigilCost = s.rerollSigilCost;
            AdventureConfig.rerollLevelCost = s.rerollLevelCost;
            AdventureConfig.enableItemLinking = s.enableItemLinking;
            AdventureConfig.itemLinkingCooldown = s.itemLinkingCooldown;
            AdventureConfig.enableManualWorldTierChanges = s.enableManualWorldTierChanges;

            AdventureConfig.setGenerationDimensions(s.generationDimensionWhitelist);
        }
        syncClientPreferences();
    }

    private static void syncClientPreferences() {
        dev.shadowsoffire.apothic_enchanting.ApothEnchConfig.syncFromClientConfig();
        ClientConfig c = getClient();
        if (c != null) {
            AdventureConfig.enableEquipmentCompare = c.enableEquipmentCompare;
            AdventureConfig.disableQuarkOnAffixItems = c.disableQuarkOnAffixItems;
            AdventureConfig.enableAffixItemEffects = c.enableAffixItemEffects;
        }
    }

    /** Parse into a detached instance. Live reload rejects edits that would be silently coerced or clamped. */
    private static ServerConfig readServerConfig(Path source, boolean liveReload, boolean persistMigration) throws IOException {
        JsonObject json = GSON.fromJson(Files.readString(source, StandardCharsets.UTF_8), JsonObject.class);
        if (json == null) throw new IllegalArgumentException("Expected a JSON object");
        int version = schemaVersion(json, ServerConfig.CURRENT_SCHEMA_VERSION);
        ServerConfig candidate = GSON.fromJson(json, ServerConfig.class);
        boolean migrated = ConfigMigration.migrateServerJson(json, candidate);
        candidate.validate();
        candidate.prepareForActivation();
        if (liveReload) {
            JsonObject normalized = GSON.fromJson(GSON.toJson(candidate), JsonObject.class);
            for (var entry : json.entrySet()) {
                String key = entry.getKey();
                if ("schemaVersion".equals(key)) {
                    if (!entry.getValue().equals(new com.google.gson.JsonPrimitive(version))) {
                        throw new IllegalArgumentException("Invalid schemaVersion");
                    }
                } else if (version == 0 && "spawnerSilkTouchHarvest".equals(key)) {
                    if (!entry.getValue().isJsonPrimitive() || !entry.getValue().getAsJsonPrimitive().isBoolean()) {
                        throw new IllegalArgumentException("Invalid spawnerSilkTouchHarvest");
                    }
                } else if (!entry.getValue().equals(normalized.get(key))) {
                    throw new IllegalArgumentException("Invalid or unknown setting: " + key);
                }
            }
        }
        if (migrated && persistMigration) {
            ConfigFiles.backup(source, ".pre-v" + version);
            atomicWrite(source, GSON.toJson(candidate));
        }
        return candidate;
    }

    private static Path lastGoodFile() {
        return configDir.resolve("apotheosis.json.last-good");
    }

    private static void rememberServerConfig(ServerConfig config) {
        String content = GSON.toJson(config);
        Path file = lastGoodFile();
        try {
            if (Files.notExists(file) || !content.equals(Files.readString(file))) atomicWrite(file, content);
        } catch (IOException ex) {
            LOGGER.warn("Could not update the last working server config at {}", file, ex);
        }
    }

    public static boolean reloadServerConfig() {
        try {
            localServerConfig = readServerConfig(getServerFile().toPath(), true, true);
            rememberServerConfig(localServerConfig);
        } catch (IOException | RuntimeException ex) {
            LOGGER.error("Keeping last working server settings. Could not reload {}", getServerFile(), ex);
            return false;
        }
        syncModuleConfigs();
        LOGGER.info("Reloaded server settings from {}", getServerFile());
        return true;
    }

    private static void loadServerConfig(ServerConfig firstServer) {
        File serverFile = getServerFile();
        if (!Files.notExists(serverFile.toPath())) {
            try {
                localServerConfig = readServerConfig(serverFile.toPath(), Files.isRegularFile(lastGoodFile()), true);
                rememberServerConfig(localServerConfig);
                return;
            } catch (UnsupportedSchema e) {
                throw e;
            } catch (IOException | com.google.gson.JsonIOException e) {
                throw new IllegalStateException("Cannot read or migrate " + serverFile, e);
            } catch (RuntimeException e) {
                LOGGER.error("Could not load {}", serverFile, e);
                if (Files.isRegularFile(lastGoodFile())) {
                    try {
                        localServerConfig = readServerConfig(lastGoodFile(), true, false);
                        LOGGER.warn("Using last accepted server settings. Correct {} and run /reload.", serverFile);
                        return;
                    } catch (IOException | RuntimeException backupError) {
                        LOGGER.error("Could not read last accepted settings", backupError);
                        throw new IllegalStateException("Both server settings files need attention", backupError);
                    }
                }
                if (!backupInvalidFile(serverFile)) throw new IllegalStateException("Could not preserve " + serverFile, e);
                firstServer = new ServerConfig();
            }
        }
        localServerConfig = firstServer;
        saveLocalServer();
    }

    private static void loadClientConfig(ClientConfig firstClient) {
        File clientFile = getClientFile();
        if (!Files.notExists(clientFile.toPath())) {
            try {
                String content = Files.readString(clientFile.toPath(), StandardCharsets.UTF_8);
                JsonObject json = GSON.fromJson(content, JsonObject.class);
                if (json == null) throw new IllegalArgumentException("Expected a JSON object");
                int version = schemaVersion(json, ClientConfig.CURRENT_SCHEMA_VERSION);
                ClientConfig loaded = GSON.fromJson(json, ClientConfig.class);
                boolean upgraded = version < ClientConfig.CURRENT_SCHEMA_VERSION;
                if (upgraded) {
                    loaded.schemaVersion = ClientConfig.CURRENT_SCHEMA_VERSION;
                }
                loaded.validate();
                LOGGER.info("Loaded client preferences from {}", clientFile.getName());
                if (upgraded) {
                    ConfigFiles.backup(clientFile.toPath(), ".pre-v" + version);
                    atomicWrite(clientFile.toPath(), GSON.toJson(loaded));
                }
                clientConfig = loaded;
                return;
            } catch (UnsupportedSchema e) {
                throw e;
            } catch (IOException | com.google.gson.JsonIOException e) {
                throw new IllegalStateException("Cannot read or migrate " + clientFile, e);
            } catch (RuntimeException e) {
                LOGGER.error("Could not read client preferences {}. Backing up the original before creating defaults.", clientFile.getName(), e);
                if (!backupInvalidFile(clientFile)) throw new IllegalStateException("Could not preserve " + clientFile, e);
                firstClient = new ClientConfig();
            }
        }
        // Save initial default client configuration
        clientConfig = firstClient;
        clientConfig.validate();
        saveClient();
    }

    private static class UnsupportedSchema extends IllegalStateException {
        UnsupportedSchema(Number version) {
            super("Unsupported config schema " + version + ". The original file has been left in place.");
        }
    }

    private static int schemaVersion(JsonObject json, int supported) {
        if (!json.has("schemaVersion")) return 0;
        var field = json.get("schemaVersion");
        if (!field.isJsonPrimitive() || !field.getAsJsonPrimitive().isNumber()) throw new IllegalArgumentException("Invalid schemaVersion");
        var version = field.getAsBigDecimal();
        if (version.compareTo(java.math.BigDecimal.valueOf(supported)) > 0) throw new UnsupportedSchema(version);
        if (version.signum() < 0) throw new IllegalArgumentException("Negative config schema");
        return version.intValueExact();
    }

    private static boolean backupInvalidFile(File file) {
        try {
            Path backup = ConfigFiles.backup(file.toPath(), ".invalid");
            LOGGER.warn("Preserved {} in {}", file, backup);
            return true;
        } catch (IOException ex) {
            LOGGER.error("Cannot preserve invalid config {}", file, ex);
            return false;
        }
    }

    /**
     * Saves local server gameplay settings atomically to disk.
     */
    public static void saveLocalServer() {
        try {
            saveServerDraft(localServerConfig);
        } catch (IOException | RuntimeException e) {
            LOGGER.error("Failed to save {}", getServerFile(), e);
        }
    }

    public static ClientConfig copyClient() {
        return GSON.fromJson(GSON.toJsonTree(clientConfig), ClientConfig.class);
    }

    public static ServerConfig copyServer() {
        return copyServer(getServer());
    }

    public static ServerConfig copyServer(ServerConfig source) {
        return GSON.fromJson(GSON.toJsonTree(source), ServerConfig.class);
    }

    public static void saveServerDraft(ServerConfig draft) throws IOException {
        saveServerDraft(draft, null);
    }

    public static void saveServerDraft(ServerConfig draft, @Nullable ServerConfig original) throws IOException {
        if (original != null && GSON.toJsonTree(original).equals(GSON.toJsonTree(draft))) return;
        var server = ServerLifecycleHooks.getCurrentServer();
        if (server == null || server.isSameThread()) {
            writeServerDraft(draft, original, server);
            return;
        }
        try {
            server.submit(() -> {
                try {
                    writeServerDraft(draft, original, server);
                } catch (IOException ex) {
                    throw new UncheckedIOException(ex);
                }
            }).join();
        } catch (CompletionException ex) {
            if (ex.getCause() instanceof UncheckedIOException io) throw io.getCause();
            if (ex.getCause() instanceof RuntimeException cause) throw cause;
            throw ex;
        }
    }

    private static void writeServerDraft(ServerConfig draft, @Nullable ServerConfig original, @Nullable MinecraftServer server) throws IOException {
        if (isRemoteServer()) throw new IllegalStateException("Remote server settings are read-only");
        if (original != null && !GSON.toJsonTree(original).equals(GSON.toJsonTree(localServerConfig))) {
            throw new IOException("Server settings changed while the screen was open. Reopen it to edit the current values.");
        }
        if (original != null && !Files.notExists(getServerFile().toPath())) {
            ServerConfig disk;
            try {
                disk = readServerConfig(getServerFile().toPath(), true, false);
            } catch (RuntimeException ex) {
                throw new IOException("The server config on disk needs attention before saving.", ex);
            }
            if (!GSON.toJsonTree(original).equals(GSON.toJsonTree(disk))) {
                throw new IOException("Server settings were edited on disk. Reload them before saving.");
            }
        }
        draft.validate();
        draft.prepareForActivation();
        atomicWrite(getServerFile().toPath(), GSON.toJson(draft));
        rememberServerConfig(draft);
        localServerConfig = draft;
        syncModuleConfigs();
        if (server != null && server.getPlayerList() != null) broadcastServerConfig(server);
    }

    public static void broadcastServerConfig(MinecraftServer server) {
        var config = new ApotheosisConfigPayload(localServerConfig);
        var adventure = new AdventureConfig.ConfigPayload();
        for (var player : server.getPlayerList().getPlayers()) {
            PayloadHelper.sendToPlayer(player, config);
            PayloadHelper.sendToPlayer(player, adventure);
        }
    }

    public static void saveClientDraft(ClientConfig draft) throws IOException {
        draft.validate();
        atomicWrite(getClientFile().toPath(), GSON.toJson(draft));
        clientConfig = draft;
        syncClientPreferences();
    }

    public static void saveClient() {
        try {
            saveClientDraft(clientConfig);
        } catch (IOException e) {
            LOGGER.error("Failed to save {}", getClientFile(), e);
        }
    }

    /**
     * Performs an atomic write using a sibling temporary file and atomic replace.
     */
    public static void atomicWrite(Path target, String content) throws IOException {
        ConfigFiles.write(target, content);
    }
}
