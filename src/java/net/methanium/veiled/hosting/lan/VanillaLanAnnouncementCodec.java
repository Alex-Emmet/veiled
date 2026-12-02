package net.methanium.veiled.hosting.lan;

import java.nio.ByteBuffer;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Optional;

/** Strict Minecraft LAN announcement framing with Veiled route hints. */
public final class VanillaLanAnnouncementCodec {
    public static final String GROUP = "224.0.2.60";
    public static final int PORT = 4445;
    public static final int MAX_BYTES = 1024;
    private static final String ROOM = "Veiled room: ";
    private static final String SERVER = "Veiled server: ";
    public enum Kind { MANAGED_ROOM, DEDICATED_SERVER }
    public record Announcement(Kind kind, String name, int port) {}
    private VanillaLanAnnouncementCodec() {}

    public static byte[] encode(Kind kind, String name, int port) {
        if (port < 1 || port > 65535) throw new IllegalArgumentException("Invalid game port");
        var clean = sanitize(name);
        String message = "[MOTD]" + (kind == Kind.MANAGED_ROOM ? ROOM : SERVER) + clean + "[/MOTD][AD]" + port + "[/AD]";
        byte[] bytes = message.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_BYTES) throw new IllegalArgumentException("LAN announcement too long");
        return bytes;
    }

    public static Optional<Announcement> decode(byte[] bytes, int offset, int length) {
        if (length < 1 || length > MAX_BYTES || offset < 0 || offset > bytes.length - length) return Optional.empty();
        try {
            String text = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes, offset, length)).toString();
            if (!text.startsWith("[MOTD]") || !text.endsWith("[/AD]")) return Optional.empty();
            int boundary = text.indexOf("[/MOTD][AD]", 6);
            if (boundary < 0 || text.indexOf("[/MOTD][AD]", boundary + 1) >= 0) return Optional.empty();
            String description = text.substring(6, boundary);
            String digits = text.substring(boundary + 11, text.length() - 5);
            if (digits.isEmpty() || digits.length() > 5 || !digits.chars().allMatch(c -> c >= '0' && c <= '9')) return Optional.empty();
            int port = Integer.parseInt(digits);
            Kind kind = description.startsWith(ROOM) ? Kind.MANAGED_ROOM
                : description.startsWith(SERVER) ? Kind.DEDICATED_SERVER : null;
            if (kind == null || port < 1 || port > 65535) return Optional.empty();
            String name = description.substring(kind == Kind.MANAGED_ROOM ? ROOM.length() : SERVER.length());
            if (!name.equals(sanitize(name))) return Optional.empty();
            return Optional.of(new Announcement(kind, name, port));
        } catch (java.nio.charset.CharacterCodingException | IllegalArgumentException invalid) { return Optional.empty(); }
    }

    private static String sanitize(String input) {
        if (input == null) return "";
        return input.codePoints().filter(c -> !Character.isISOControl(c) && c != '[' && c != ']')
            .limit(120).collect(StringBuilder::new, StringBuilder::appendCodePoint, StringBuilder::append).toString();
    }
}
