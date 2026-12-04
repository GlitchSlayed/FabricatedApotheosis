package dev.shadowsoffire.placebo.dynreg;

import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.function.Consumer;

import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;

import com.google.common.collect.ImmutableMap;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;

import dev.shadowsoffire.placebo.dynreg.tag.DynamicHolderSet;
import dev.shadowsoffire.placebo.dynreg.tag.DynamicTagKey;
import dev.shadowsoffire.placebo.network.PayloadHelper;
import net.fabricmc.fabric.api.resource.IdentifiableResourceReloadListener;
import net.minecraft.core.HolderLookup;
import net.minecraft.resources.FileToIdConverter;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimplePreparableReloadListener;
import net.minecraft.util.DependencySorter;
import net.minecraft.util.profiling.ProfilerFiller;

/**
 * A reload-safe dynamic registry that loads JSON elements from data packs.
 * <p>
 * Supports atomic reload application, actionable validation error reporting,
 * network synchronization, and automatic holder/cache invalidation.
 *
 * @param <R> The element type.
 */
public abstract class DynamicRegistry<R> extends SimplePreparableReloadListener<Map<Identifier, JsonElement>> implements IdentifiableResourceReloadListener, DependencySorter.Entry<Identifier> {

    private static final Map<Identifier, DynamicRegistry<?>> ALL_REGISTRIES = new ConcurrentHashMap<>();

    protected final Logger logger;
    protected final Identifier id;
    protected final String path;
    protected final RegistrySerializer<R> serializer;

    protected volatile Map<Identifier, R> registry = Collections.emptyMap();
    protected final Map<Identifier, DynamicHolder<R>> holders = new ConcurrentHashMap<>();
    protected final Map<Identifier, DynamicHolderSet.Named<R>> tags = new ConcurrentHashMap<>();
    protected final List<Runnable> callbacks = new ArrayList<>();

    // Client-side staged map during network sync
    protected final Map<Identifier, R> clientStaged = new ConcurrentHashMap<>();
    protected final Set<Identifier> dependencies = new java.util.concurrent.CopyOnWriteArraySet<>();
    protected volatile int prepareParseErrors = 0;
    private boolean hasServerGeneration;
    private boolean acceptedServerReload;

    public boolean acceptedServerReload() {
        return acceptedServerReload;
    }

    public DynamicRegistry(Logger logger, Identifier id, RegistrySerializer<R> serializer) {
        this(logger, id, id.getPath(), serializer);
    }

    public DynamicRegistry(Logger logger, Identifier id, String path, RegistrySerializer<R> serializer) {
        this.logger = logger;
        this.id = id;
        this.path = path;
        this.serializer = serializer;

        if (!this.id.equals(Identifier.fromNamespaceAndPath("apotheosis", "rarities"))
            && !this.id.equals(Identifier.fromNamespaceAndPath("apotheosis", "gear_sets"))
            && !this.id.getNamespace().equals("apothic_enchanting")
            && !this.id.getNamespace().equals("test")) {
            this.dependencies.add(Identifier.fromNamespaceAndPath("apotheosis", "rarities"));
        }

        registerRegistry(this);
    }

    public DynamicRegistry<R> dependsOn(Identifier id) {
        this.dependencies.add(id);
        return this;
    }

    public DynamicRegistry<R> dependsOn(DynamicRegistry<?> other) {
        this.dependencies.add(other.getId());
        return this;
    }

    @Override
    public Collection<Identifier> getFabricDependencies() {
        return Collections.unmodifiableCollection(this.dependencies);
    }

    @Override
    public void visitRequiredDependencies(Consumer<Identifier> visitor) {
        dependencies.forEach(visitor);
    }

    @Override
    public void visitOptionalDependencies(Consumer<Identifier> visitor) {}

    public void registerToBus() {
        registerRegistry(this);
    }

    public static synchronized void registerRegistry(DynamicRegistry<?> reg) {
        DynamicRegistry<?> existing = ALL_REGISTRIES.get(reg.getId());
        if (existing == reg) {
            return;
        }
        if (existing != null) {
            throw new IllegalArgumentException("Duplicate dynamic registry registered with ID: " + reg.getId());
        }
        ALL_REGISTRIES.put(reg.getId(), reg);
        try {
            net.fabricmc.fabric.api.resource.ResourceManagerHelper.get(net.minecraft.server.packs.PackType.SERVER_DATA).registerReloadListener(reg);
            net.fabricmc.fabric.api.resource.v1.ResourceLoader.get(net.minecraft.server.packs.PackType.SERVER_DATA)
                .addListenerOrdering(reg.getId(), dev.shadowsoffire.placebo.dynreg.tag.DynamicTagManager.ID);
            reg.logger.info("Registered dynamic registry '{}' as server data reload listener", reg.getId());
        } catch (Throwable t) {
            reg.logger.error("Failed to register reload listener for dynamic registry '{}'", reg.getId(), t);
        }
    }

    @Nullable
    public static DynamicRegistry<?> getRegistry(Identifier id) {
        return ALL_REGISTRIES.get(id);
    }

    public static Collection<DynamicRegistry<?>> getAllRegistries() {
        return Collections.unmodifiableCollection(ALL_REGISTRIES.values());
    }

    public static Map<Identifier, DynamicRegistry<?>> allRegistries() {
        return Collections.unmodifiableMap(ALL_REGISTRIES);
    }

    public Logger getLogger() {
        return this.logger;
    }

    public Identifier getId() {
        return this.id;
    }

    @Override
    public Identifier getFabricId() {
        return this.id;
    }

    public String getPath() {
        return this.path;
    }

    public RegistrySerializer<R> getSerializer() {
        return this.serializer;
    }

    public boolean containsKey(Identifier key) {
        return this.registry.containsKey(key);
    }

    @Nullable
    public R get(Identifier key) {
        return this.registry.get(key);
    }

    @Nullable
    public R getValue(Identifier key) {
        return this.get(key);
    }

    public DynamicHolderSet.Named<R> getOrCreateTag(DynamicTagKey<R> key) {
        return this.tags.computeIfAbsent(key.id(), id -> new DynamicHolderSet.Named<>(this, key));
    }

    @Nullable
    public DynamicHolderSet.Named<R> getTag(DynamicTagKey<R> key) {
        return this.tags.get(key.id());
    }

    public void bindTags(Map<Identifier, List<Identifier>> resolvedTags) {
        for (DynamicHolderSet.Named<R> named : this.tags.values()) {
            named.unbind();
        }
        for (Map.Entry<Identifier, List<Identifier>> entry : resolvedTags.entrySet()) {
            DynamicTagKey<R> key = DynamicTagKey.create(this, entry.getKey());
            DynamicHolderSet.Named<R> named = this.getOrCreateTag(key);
            List<DynamicHolder<R>> holderList = new ArrayList<>();
            for (Identifier id : entry.getValue()) {
                holderList.add(this.holder(id));
            }
            named.bind(holderList);
        }
    }

    public Set<Identifier> getKeys() {
        return this.registry.keySet();
    }

    @Nullable
    public Identifier getKey(R value) {
        for (Map.Entry<Identifier, R> entry : this.registry.entrySet()) {
            if (entry.getValue() == value) {
                return entry.getKey();
            }
        }
        return null;
    }

    public Collection<R> getValues() {
        return this.registry.values();
    }

    public Map<Identifier, R> getEntries() {
        return this.registry;
    }

    public DynamicHolder<R> holder(Identifier key) {
        return this.holders.computeIfAbsent(key, id -> new DynamicHolder<>(this, id));
    }

    public DynamicHolder<R> holder(R value) {
        Identifier key = this.getKey(value);
        return key != null ? this.holder(key) : this.emptyHolder();
    }

    public DynamicHolder<R> emptyHolder() {
        return this.holder(DynamicHolder.EMPTY);
    }

    public com.mojang.serialization.Codec<DynamicHolder<R>> holderCodec() {
        return Identifier.CODEC.xmap(this::holder, DynamicHolder::getId);
    }

    public net.minecraft.network.codec.StreamCodec<io.netty.buffer.ByteBuf, DynamicHolder<R>> holderStreamCodec() {
        return Identifier.STREAM_CODEC.map(this::holder, DynamicHolder::getId);
    }

    public synchronized void addCallback(Runnable callback) {
        this.callbacks.add(callback);
    }

    @Override
    protected Map<Identifier, JsonElement> prepare(ResourceManager manager, ProfilerFiller profiler) {
        this.prepareParseErrors = 0;
        Map<Identifier, JsonElement> prepared = new HashMap<>();
        Set<String> searchPaths = new java.util.LinkedHashSet<>();
        searchPaths.add(this.id.getNamespace() + "/" + this.id.getPath());
        if (this.path != null && !this.path.equals(this.id.getPath())) {
            searchPaths.add(this.path);
        }
        searchPaths.add(this.id.getPath());

        for (String searchPath : searchPaths) {
            FileToIdConverter converter = FileToIdConverter.json(searchPath);
            for (Map.Entry<Identifier, Resource> entry : converter.listMatchingResources(manager).entrySet()) {
                Identifier fullPath = entry.getKey();
                Identifier resourceId = converter.fileToId(fullPath);

                if (resourceId.getPath().startsWith(this.id.getNamespace() + "/")) {
                    resourceId = Identifier.fromNamespaceAndPath(resourceId.getNamespace(), resourceId.getPath().substring(this.id.getNamespace().length() + 1));
                }

                if (prepared.containsKey(resourceId)) {
                    continue;
                }

                try (Reader reader = entry.getValue().openAsReader()) {
                    JsonElement json = JsonParser.parseReader(reader);
                    prepared.put(resourceId, json);
                } catch (Exception e) {
                    this.prepareParseErrors++;
                    this.logger.error("Failed to parse JSON file '{}' for dynamic registry '{}': {}", fullPath, this.id, e.getMessage(), e);
                }
            }
        }
        this.logger.info("Dynamic registry '{}' discovered {} entries from datapacks across search paths {}", this.id, prepared.size(), searchPaths);
        return prepared;
    }

    protected static volatile net.minecraft.core.HolderLookup.Provider activeLookup = null;
    private static volatile java.util.function.Supplier<net.minecraft.core.HolderLookup.Provider> clientLookupSupplier = null;

    public static void setActiveLookup(net.minecraft.core.HolderLookup.Provider lookup) {
        activeLookup = lookup;
    }

    public synchronized void registerForTesting(Identifier id, R value) {
        Map<Identifier, R> next = new HashMap<>(this.registry);
        next.put(id, value);
        this.commitReload(ImmutableMap.copyOf(next), ReloadType.SERVER);
    }

    public static void setClientLookupSupplier(java.util.function.Supplier<net.minecraft.core.HolderLookup.Provider> supplier) {
        clientLookupSupplier = supplier;
    }

    public static void clearActiveLookup() {
        activeLookup = null;
    }

    public static net.minecraft.core.HolderLookup.Provider getActiveLookup() {
        var server = net.neoforged.neoforge.server.ServerLifecycleHooks.getCurrentServer();
        if (server != null) {
            if (activeLookup != null) {
                return activeLookup;
            }
            return server.registryAccess();
        }
        if (clientLookupSupplier != null) {
            try {
                var lookup = clientLookupSupplier.get();
                if (lookup != null) {
                    return lookup;
                }
            } catch (Throwable ignored) {
                // Client not initialized or running in dedicated server environment
            }
        }
        if (activeLookup != null) {
            return activeLookup;
        }
        return net.minecraft.core.RegistryAccess.fromRegistryOfRegistries(net.minecraft.core.registries.BuiltInRegistries.REGISTRY);
    }

    protected com.mojang.serialization.DynamicOps<JsonElement> createOps() {
        return net.minecraft.resources.RegistryOps.create(JsonOps.INSTANCE, getActiveLookup());
    }

    @Override
    protected void apply(Map<Identifier, JsonElement> prepared, ResourceManager manager, ProfilerFiller profiler) {
        this.acceptedServerReload = false;
        this.logger.info("Applying dynamic registry '{}' ({} entries prepared)", this.id, prepared.size());

        Map<Identifier, R> staged = new HashMap<>();
        List<String> errors = new ArrayList<>();
        com.mojang.serialization.DynamicOps<JsonElement> ops = this.createOps();

        // Atomic validation & deserialization
        for (Map.Entry<Identifier, JsonElement> entry : prepared.entrySet()) {
            Identifier entryId = entry.getKey();
            JsonElement json = entry.getValue();

            try {
                R value = this.serializer.codec().parse(ops, json).getOrThrow();
                this.validateItem(entryId, value);
                staged.put(entryId, value);
            } catch (RuntimeException ex) {
                String message = "Invalid element '" + entryId + "' in registry '" + this.id + "': " + ex.getMessage();
                errors.add(message);
                this.logger.error(message, ex);
            }
        }

        boolean generationValid = true;
        try {
            this.validateGeneration(staged, ReloadType.SERVER);
        } catch (Exception e) {
            generationValid = false;
            String errorMsg = "Whole-generation validation failed for registry '" + this.id + "': " + e.getMessage();
            errors.add(errorMsg);
            this.logger.error(errorMsg, e);
        }

        int parseErrors = this.prepareParseErrors;
        this.prepareParseErrors = 0;

        // Actionable validation error handling without partial corruption
        if (!errors.isEmpty() || parseErrors > 0) {
            this.logger.error("Dynamic registry '{}' encountered {} validation error(s) and {} parse error(s).", this.id, errors.size(), parseErrors);
            if (this.hasServerGeneration) {
                this.logger.error("Preserving previous valid generation for registry '{}' ({} entries) due to reload errors.", this.id, this.registry.size());
                return;
            }
            if (!generationValid) {
                this.logger.error("Initial load for registry '{}' failed whole-generation validation.", this.id);
                return;
            }
            this.logger.warn("Dynamic registry '{}': applying {} valid entries during initial load and logging diagnostics.", this.id, staged.size());
        }

        // Only clear derived indexes once a replacement has passed validation.
        this.beginReload(ReloadType.SERVER);
        this.commitReload(ImmutableMap.copyOf(staged));
        this.acceptedServerReload = true;
    }

    protected void validateGeneration(Map<Identifier, R> staged, ReloadType type) {
        // Subclasses may implement whole-generation or cross-entry validation
    }

    protected void validateItem(Identifier id, R item) {
        // Subclasses may implement custom semantic validation
    }

    protected synchronized void commitReload(Map<Identifier, R> newEntries, ReloadType reloadType) {
        // 1. Swap registry map atomically
        this.registry = newEntries;

        // 2. Invalidate / rebind holders
        for (DynamicHolder<R> holder : this.holders.values()) {
            holder.unbind();
            holder.bind();
        }
        for (DynamicHolderSet.Named<R> named : this.tags.values()) {
            named.unbind();
        }

        // 3. Fire cache invalidation callbacks
        for (Runnable callback : this.callbacks) {
            try {
                callback.run();
            } catch (Exception e) {
                this.logger.error("Error executing reload callback in dynamic registry '{}'", this.id, e);
            }
        }

        this.onReload();
        this.onReload(reloadType);
        if (reloadType == ReloadType.SERVER) this.hasServerGeneration = true;
        this.logger.info("Dynamic registry '{}' reload complete ({} entries active)", this.id, this.registry.size());
    }

    protected synchronized void commitReload(Map<Identifier, R> newEntries) {
        this.commitReload(newEntries, ReloadType.SERVER);
    }

    public enum ReloadType {
        SERVER,
        CLIENT,
        INTEGRATED_CLIENT
    }

    protected void beginReload(ReloadType type) {
    }

    protected void onReload(ReloadType type) {
    }

    protected void onReload() {
        // Hook for subclasses
    }

    // Network Synchronization
    public void syncToPlayer(ServerPlayer player) {
        if (!this.serializer.isSynced()) return;

        List<DynRegPayloads.Content> contents;
        try {
            contents = this.encodeSyncContents(player.level().registryAccess());
        } catch (RuntimeException ex) {
            this.logger.error("Cannot sync registry '{}' to {}", this.id, player.getName().getString(), ex);
            return;
        }
        PayloadHelper.sendToPlayer(player, new DynRegPayloads.Start(this.id));
        for (var content : contents) {
            PayloadHelper.sendToPlayer(player, content);
        }
        Map<Identifier, List<Identifier>> tagMap = new HashMap<>();
        for (Map.Entry<Identifier, DynamicHolderSet.Named<R>> entry : this.tags.entrySet()) {
            if (entry.getValue().isBound()) {
                tagMap.put(entry.getKey(), entry.getValue().stream().map(DynamicHolder::getId).toList());
            }
        }
        if (!tagMap.isEmpty()) {
            PayloadHelper.sendToPlayer(player, new DynRegPayloads.Tags(this.id, tagMap));
        }

        PayloadHelper.sendToPlayer(player, new DynRegPayloads.End(this.id));
    }

    protected List<DynRegPayloads.Content> encodeSyncContents(HolderLookup.Provider lookup) {
        // A holder codec needs the same registry ownership information when writing as when reading.
        var ops = lookup.createSerializationContext(JsonOps.INSTANCE);
        List<DynRegPayloads.Content> contents = new ArrayList<>(this.registry.size());
        for (var entry : this.registry.entrySet()) {
            try {
                String json = this.serializer.codec().encodeStart(ops, entry.getValue()).getOrThrow().toString();
                if (json.getBytes(StandardCharsets.UTF_8).length > DynRegPayloads.Content.MAX_JSON_BYTES) {
                    throw new IllegalArgumentException("Entry exceeds the sync payload size limit");
                }
                contents.add(new DynRegPayloads.Content(this.id, entry.getKey(), json));
            } catch (RuntimeException ex) {
                throw new IllegalArgumentException("Cannot encode " + entry.getKey() + " in registry " + this.id, ex);
            }
        }
        return contents;
    }

    private final Map<Identifier, List<Identifier>> clientStagedTags = new HashMap<>();

    private boolean clientSyncFailed;

    public synchronized void clearClientSession() {
        if (!this.serializer.isSynced() || net.neoforged.neoforge.server.ServerLifecycleHooks.getCurrentServer() != null) return;
        endSession(ReloadType.CLIENT);
    }

    synchronized void endSession(ReloadType type) {
        this.initClientSync();
        if (this.hasServerGeneration || !this.registry.isEmpty() || !this.tags.isEmpty()) {
            this.beginReload(type);
            this.commitReload(Map.of(), type);
        }
        this.hasServerGeneration = false;
        this.acceptedServerReload = false;
        this.prepareParseErrors = 0;
    }

    public synchronized void initClientSync() {
        this.clientSyncFailed = false;
        this.clientStaged.clear();
        this.clientStagedTags.clear();
    }

    public synchronized void acceptClientTags(Map<Identifier, List<Identifier>> tags) {
        this.clientStagedTags.clear();
        this.clientStagedTags.putAll(tags);
    }

    public synchronized void acceptClientContent(Identifier entryId, JsonElement json) {
        if (net.neoforged.neoforge.server.ServerLifecycleHooks.getCurrentServer() != null) {
            return;
        }
        try {
            R value = this.serializer.codec().parse(this.createOps(), json).getOrThrow();
            this.clientStaged.put(entryId, value);
        } catch (RuntimeException ex) {
            rejectClientContent(entryId, ex);
        }
    }

    synchronized void rejectClientContent(Identifier entryId, RuntimeException error) {
        this.clientSyncFailed = true;
        this.logger.error("Keeping previous registry '{}': invalid synced entry '{}'", this.id, entryId, error);
    }

    public synchronized void completeClientSync() {
        if (net.neoforged.neoforge.server.ServerLifecycleHooks.getCurrentServer() != null) {
            this.clientStaged.clear();
            this.clientStagedTags.clear();
            this.logger.info("Integrated client sync preserved authoritative server registry for '{}'", this.id);
            return;
        }
        if (!this.clientSyncFailed) {
            try {
                this.validateGeneration(this.clientStaged, ReloadType.CLIENT);
            } catch (RuntimeException ex) {
                this.logger.error("Keeping previous registry '{}': invalid synced generation", this.id, ex);
                this.clientSyncFailed = true;
            }
        }
        if (this.clientSyncFailed) {
            this.clientStaged.clear();
            this.clientStagedTags.clear();
            return;
        }
        this.beginReload(ReloadType.CLIENT);
        this.commitReload(ImmutableMap.copyOf(this.clientStaged), ReloadType.CLIENT);
        if (!this.clientStagedTags.isEmpty()) {
            this.bindTags(this.clientStagedTags);
            this.clientStagedTags.clear();
        }
        this.clientStaged.clear();
        this.logger.info("Client synchronization complete for dynamic registry '{}'", this.id);
    }
}
