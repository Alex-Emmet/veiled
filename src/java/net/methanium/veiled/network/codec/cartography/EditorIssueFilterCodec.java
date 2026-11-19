package net.methanium.veiled.network.codec.cartography;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.network.RegistryFriendlyByteBuf;

public final class EditorIssueFilterCodec {
    public record Filter(String query, String severity, String category, List<String> translatedCodes) {
        public Filter { translatedCodes = List.copyOf(translatedCodes); }
    }
    private static final int MAX_CODES = 1024;
    private EditorIssueFilterCodec() {}

    public static void write(RegistryFriendlyByteBuf buffer, String query, String severity,
            String category, List<String> codes) {
        if (codes.size() > MAX_CODES) throw new IllegalArgumentException("Invalid translated code count");
        buffer.writeUtf(query, 120);
        buffer.writeUtf(severity, 20);
        buffer.writeUtf(category, 80);
        buffer.writeVarInt(codes.size());
        for (var code : codes) buffer.writeUtf(code, 256);
    }

    public static Filter read(RegistryFriendlyByteBuf buffer) {
        String query = buffer.readUtf(120);
        String severity = buffer.readUtf(20);
        String category = buffer.readUtf(80);
        int count = buffer.readVarInt();
        if (count < 0 || count > MAX_CODES) throw new IllegalArgumentException("Invalid translated code count");
        var codes = new ArrayList<String>(count);
        for (int i = 0; i < count; i++) codes.add(buffer.readUtf(256));
        return new Filter(query, severity, category, codes);
    }
}
