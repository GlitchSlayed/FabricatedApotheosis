package dev.shadowsoffire.apotheosis.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

public class ApotheosisConfigTest {

    @BeforeEach
    public void setup(@TempDir Path tempDir) {
        ApotheosisConfig.setConfigDir(tempDir);
        ApotheosisConfig.clearRemoteServerConfig();
    }

    @Test
    public void testAtomicWrite(@TempDir Path tempDir) throws IOException {
        Path targetFile = tempDir.resolve("test_config.json");
        String content = "{\"test\": 123}";

        ApotheosisConfig.atomicWrite(targetFile, content);

        assertTrue(Files.exists(targetFile));
        assertEquals(content, Files.readString(targetFile));

        // Verify no leftover .tmp files
        File[] tmpFiles = tempDir.toFile().listFiles((dir, name) -> name.endsWith(".tmp"));
        assertEquals(0, tmpFiles != null ? tmpFiles.length : 0);
    }

    @Test
    public void testRemoteOverrideAndDisconnectClearing() {
        // Ensure starting in local state
        ApotheosisConfig.clearRemoteServerConfig();
        assertFalse(ApotheosisConfig.isRemoteServer());

        int localSilkLevel = ApotheosisConfig.getLocalServer().spawnerSilkLevel;
        assertEquals(localSilkLevel, ApotheosisConfig.getServer().spawnerSilkLevel);

        // Simulate remote server sending authoritative settings
        ServerConfig remoteConfig = new ServerConfig();
        remoteConfig.spawnerSilkLevel = 7;
        remoteConfig.knowledgeMultiplier = 16.0F;

        ApotheosisConfig.setRemoteServerConfig(remoteConfig);
        assertTrue(ApotheosisConfig.isRemoteServer());
        assertEquals(7, ApotheosisConfig.getServer().spawnerSilkLevel, "Remote authoritative setting must override local setting");
        assertEquals(16.0F, ApotheosisConfig.getServer().knowledgeMultiplier);

        // Simulate disconnect from remote server
        ApotheosisConfig.clearRemoteServerConfig();
        assertFalse(ApotheosisConfig.isRemoteServer());
        assertEquals(localSilkLevel, ApotheosisConfig.getServer().spawnerSilkLevel, "Disconnect must clear remote state and restore local settings");
    }

    @Test
    public void testLoadAndSavePersistence() {
        // Change local server setting and save
        ApotheosisConfig.getLocalServer().spawnerSilkLevel = 4;
        ApotheosisConfig.getClient().bossHealthBarGlow = false;

        ApotheosisConfig.saveLocalServer();
        ApotheosisConfig.saveClient();

        assertTrue(Files.exists(ApotheosisConfig.getServerFile().toPath()));
        assertTrue(Files.exists(ApotheosisConfig.getClientFile().toPath()));

        // Reload from disk
        ApotheosisConfig.load();

        assertEquals(4, ApotheosisConfig.getLocalServer().spawnerSilkLevel);
        assertFalse(ApotheosisConfig.getClient().bossHealthBarGlow);
    }

    @Test
    public void testReloadPublishesOnlyValidSettings() throws IOException {
        ServerConfig original = ApotheosisConfig.copyServer();
        Path path = ApotheosisConfig.getServerFile().toPath();
        try {
            Files.writeString(path, """
                {"schemaVersion":2,"upgradeSigilCost":7,"protectionFormula":"1 / (1 + protPoints)"}
                """);
            assertTrue(ApotheosisConfig.reloadServerConfig());
            ServerConfig accepted = ApotheosisConfig.getServer();
            assertEquals(7, dev.shadowsoffire.apotheosis.AdventureConfig.upgradeSigilCost);
            assertEquals(0.25F, dev.shadowsoffire.apotheosis.attributes.api.ALCombatRules.getProtDamageReduction(3F));
            assertEquals(ServerConfig.CURRENT_SCHEMA_VERSION, accepted.schemaVersion);

            for (String invalid : java.util.List.of("{", "null", "{\"upgradeSigilCost\":99}",
                "{\"enableAdventure\":\"yes\"}", "{\"schemaVersion\":999}", "{\"armorFormula\":\"" + " ".repeat(32768) + "\"}", "{\"armorFormula\":\"unknown + 1\"}")) {
                Files.writeString(path, invalid);
                assertFalse(ApotheosisConfig.reloadServerConfig());
                assertSame(accepted, ApotheosisConfig.getServer());
                assertEquals(invalid, Files.readString(path));
                assertEquals(7, dev.shadowsoffire.apotheosis.AdventureConfig.upgradeSigilCost);
            }

            Files.writeString(path, "{\"upgradeSigilCost\":4}");
            assertTrue(ApotheosisConfig.reloadServerConfig());
            assertEquals(4, dev.shadowsoffire.apotheosis.AdventureConfig.upgradeSigilCost);
        } finally {
            ApotheosisConfig.saveServerDraft(original);
        }
    }

    @Test
    public void testRestartRecoveryAndFutureSchema() throws IOException {
        Path path = ApotheosisConfig.getServerFile().toPath();
        String valid = "{\"schemaVersion\":3,\"upgradeSigilCost\":7}";
        Files.writeString(path, valid);
        assertTrue(ApotheosisConfig.reloadServerConfig());
        Files.writeString(path, "{broken");
        ApotheosisConfig.load();
        assertEquals(7, ApotheosisConfig.getServer().upgradeSigilCost);
        assertEquals("{broken", Files.readString(path));
        Files.writeString(path, valid.replace("7", "5"));
        assertTrue(ApotheosisConfig.reloadServerConfig());
        assertEquals(5, ApotheosisConfig.getServer().upgradeSigilCost);
        String future = "{\"schemaVersion\":999,\"newOption\":true}";
        Files.writeString(path, future);
        assertThrows(IllegalStateException.class, ApotheosisConfig::load);
        assertEquals(future, Files.readString(path));
        Files.writeString(path, valid);
        Path client = ApotheosisConfig.getClientFile().toPath();
        Files.writeString(client, future);
        assertThrows(IllegalStateException.class, ApotheosisConfig::load);
        assertEquals(future, Files.readString(client));
    }

    @Test
    public void testLegacyImportOnlyFillsMissingFiles() throws IOException {
        var legacy = Files.createDirectories(ApotheosisConfig.getLegacyDir().toPath()).resolve("pack.cfg");
        Files.writeString(legacy, "I:Spawner Silk Level=6\nB:Enable Equipment Comparisons=false\n");
        var server = ApotheosisConfig.getServerFile().toPath();
        Files.writeString(server, "{\"schemaVersion\":3,\"spawnerSilkLevel\":4}");
        ApotheosisConfig.load();
        assertEquals(4, ApotheosisConfig.getLocalServer().spawnerSilkLevel);
        assertFalse(ApotheosisConfig.getClient().enableEquipmentCompare);
        Files.writeString(legacy, "I:Spawner Silk Level=2\nB:Enable Equipment Comparisons=true\n");
        ApotheosisConfig.load();
        assertEquals(4, ApotheosisConfig.getLocalServer().spawnerSilkLevel);
        assertFalse(ApotheosisConfig.getClient().enableEquipmentCompare);
    }

    @Test
    public void testStaleConfigDraftCannotOverwriteReload() throws IOException {
        Path file = ApotheosisConfig.getServerFile().toPath();
        Files.writeString(file, "{\"schemaVersion\":3,\"upgradeSigilCost\":4}");
        assertTrue(ApotheosisConfig.reloadServerConfig());
        var original = ApotheosisConfig.copyServer();
        var draft = ApotheosisConfig.copyServer(original);
        draft.upgradeSigilCost = 5;
        String newer = "{\"schemaVersion\":3,\"upgradeSigilCost\":6}";
        Files.writeString(file, "{unfinished");
        assertThrows(IOException.class, () -> ApotheosisConfig.saveServerDraft(draft, original));
        assertEquals("{unfinished", Files.readString(file));
        Files.writeString(file, newer);
        assertThrows(IOException.class, () -> ApotheosisConfig.saveServerDraft(draft, original));
        assertEquals(newer, Files.readString(file));
        assertTrue(ApotheosisConfig.reloadServerConfig());
        assertThrows(IOException.class, () -> ApotheosisConfig.saveServerDraft(draft, original));
        assertEquals(newer, Files.readString(file));
    }

    @Test
    public void testDraftIsolationAndRemoteSaveGuard() throws IOException {
        ServerConfig original = ApotheosisConfig.getLocalServer();
        ServerConfig draft = ApotheosisConfig.copyServer();
        draft.generationDimensionWhitelist.clear();
        draft.armorFormula = "unknown";
        assertThrows(IllegalArgumentException.class, () -> ApotheosisConfig.saveServerDraft(draft));
        assertSame(original, ApotheosisConfig.getLocalServer());
        assertFalse(Files.exists(ApotheosisConfig.getServerFile().toPath()));

        ApotheosisConfig.setRemoteServerConfig(new ServerConfig());
        try {
            assertThrows(IllegalStateException.class, () -> ApotheosisConfig.saveServerDraft(new ServerConfig()));
            assertFalse(Files.exists(ApotheosisConfig.getServerFile().toPath()));
        } finally {
            ApotheosisConfig.clearRemoteServerConfig();
        }
    }
}
