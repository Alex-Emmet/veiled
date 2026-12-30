package net.methanium.veiled.network.codec.cartography;

import java.util.HexFormat;
import net.methanium.veiled.map.navigation.DestinationKey;
import net.methanium.veiled.map.navigation.PathLink;
import net.minecraft.network.FriendlyByteBuf;

public final class PathNetworkViewCodec {
    private static final int DESTINATION_BYTES = 32;

    private PathNetworkViewCodec() {}

    public static void writeDestination(FriendlyByteBuf buffer, DestinationKey destination) {
        buffer.writeBytes(HexFormat.of().parseHex(destination.digest()));
    }

    public static DestinationKey readDestination(FriendlyByteBuf buffer) {
        byte[] digest = new byte[DESTINATION_BYTES];
        buffer.readBytes(digest);
        return new DestinationKey(HexFormat.of().formatHex(digest));
    }

    public static void writePreference(FriendlyByteBuf buffer, PathLink.Preference preference) {
        buffer.writeByte(preference.ordinal());
    }

    public static PathLink.Preference readPreference(FriendlyByteBuf buffer) {
        int value = buffer.readUnsignedByte();
        if (value >= PathLink.Preference.values().length) throw new IllegalArgumentException("Invalid path link preference");
        return PathLink.Preference.values()[value];
    }

    public static void writeDirection(FriendlyByteBuf buffer, PathLink.Direction direction) {
        buffer.writeByte(switch (direction) {
            case FORWARD -> 1;
            case BOTH -> 2;
        });
    }

    public static PathLink.Direction readDirection(FriendlyByteBuf buffer) {
        return switch (buffer.readUnsignedByte()) {
            case 1 -> PathLink.Direction.FORWARD;
            case 2 -> PathLink.Direction.BOTH;
            default -> throw new IllegalArgumentException("Invalid path direction");
        };
    }
}
