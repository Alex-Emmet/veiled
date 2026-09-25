package net.methanium.veiled.network;

import java.util.ArrayList;
import java.util.List;

import net.methanium.veiled.network.view.RoleSetupEntryView;
import net.methanium.veiled.network.view.RoleSetupView;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;

public final class RoleSetupViewCodec {
    private RoleSetupViewCodec() {}

    public static final StreamCodec<RegistryFriendlyByteBuf, RoleSetupView> CODEC =
        StreamCodec.of(RoleSetupViewCodec::write, RoleSetupViewCodec::read);

    private static void write(RegistryFriendlyByteBuf buffer, RoleSetupView view) {
        buffer.writeBoolean(view.presetId() != null);
        if (view.presetId() != null) buffer.writeUtf(view.presetId());
        buffer.writeVarInt(view.roles().size());
        for (RoleSetupEntryView entry : view.roles()) {
            RolePublicViewCodec.write(buffer, entry.role());
            buffer.writeBoolean(entry.enabled());
            buffer.writeBoolean(entry.allowedByPreset());
        }
    }

    private static RoleSetupView read(RegistryFriendlyByteBuf buffer) {
        String presetId = buffer.readBoolean() ? buffer.readUtf() : null;
        int size = buffer.readVarInt();
        if (size < 0 || size > 4096) throw new IllegalArgumentException("Invalid role setup size: " + size);
        List<RoleSetupEntryView> roles = new ArrayList<>(size);
        for (int index = 0; index < size; index++) {
            roles.add(new RoleSetupEntryView(RolePublicViewCodec.read(buffer), buffer.readBoolean(), buffer.readBoolean()));
        }
        return new RoleSetupView(presetId, roles);
    }
}
