package dev.shadowsoffire.apotheosis.config.network;

import dev.shadowsoffire.apotheosis.config.ServerConfig;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/**
 * Server-to-client packet that synchronizes authoritative gameplay configuration.
 */
public record ApotheosisConfigPayload(ServerConfig config) implements CustomPacketPayload {

    public static final Type<ApotheosisConfigPayload> TYPE = new Type<>(Identifier.fromNamespaceAndPath("apotheosis", "config_sync"));

    public static final StreamCodec<RegistryFriendlyByteBuf, ApotheosisConfigPayload> CODEC = StreamCodec.composite(
        ServerConfig.STREAM_CODEC, ApotheosisConfigPayload::config,
        ApotheosisConfigPayload::new
    );

    @Override
    public Type<ApotheosisConfigPayload> type() {
        return TYPE;
    }
}
