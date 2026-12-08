package net.methanium.veiled.network.codec.common;

import net.methanium.veiled.debug.performance.PerformanceCounter;
import net.methanium.veiled.debug.performance.PerformanceRegistry;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.debug.performance.PerformanceTimer;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;

public final class MeasuredPayloadCodec {
    private MeasuredPayloadCodec() {}
    public static <T> StreamCodec<RegistryFriendlyByteBuf, T> measure(PerformanceCounter bytes, StreamCodec<RegistryFriendlyByteBuf, T> delegate) {
        return StreamCodec.of((buffer, value) -> {
            int start = buffer.writerIndex();
            try (var scope = PerformanceTimer.start(PerformanceStage.NETWORK_PAYLOAD_ENCODE)) { delegate.encode(buffer, value); }
            PerformanceRegistry.shared.add(bytes, buffer.writerIndex() - start);
        }, delegate::decode);
    }
}
