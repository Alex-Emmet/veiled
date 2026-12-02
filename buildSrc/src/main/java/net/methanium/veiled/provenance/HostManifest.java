package net.methanium.veiled.provenance;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

public final class HostManifest {
    private static final int SCHEMA = 2;
    private static final HexFormat HEX = HexFormat.of();

    public record Input(String kind, String logicalName, long byteLength, String sha256) {
        public Input {
            if (!List.of("source", "resource", "build", "artifact").contains(kind)
                    || logicalName.isBlank() || logicalName.contains("\\")
                    || logicalName.codePoints().anyMatch(Character::isISOControl)
                    || (logicalName.startsWith("/") && !kind.equals("artifact"))
                    || List.of(logicalName.split("/")).contains("..")
                    || byteLength < 0 || !sha256.matches("[a-f0-9]{64}")) {
                throw new IllegalArgumentException("Invalid provenance input identity or digest");
            }
        }
    }

    public static byte[] encode(Map<String, String> publicFacts, Collection<Input> supplied) throws IOException {
        var facts = new TreeMap<>(Map.copyOf(publicFacts));
        var inputs = supplied.stream().sorted(Comparator.comparing(Input::kind).thenComparing(Input::logicalName)).toList();
        var identities = new HashSet<List<String>>();
        var bytes = new ByteArrayOutputStream();
        try (var out = new DataOutputStream(bytes)) {
            frame(out, "veiled-host-provenance");
            out.writeInt(SCHEMA);
            out.writeInt(facts.size());
            for (var fact : facts.entrySet()) {
                frame(out, fact.getKey());
                frame(out, fact.getValue());
            }
            out.writeInt(inputs.size());
            for (var input : inputs) {
                if (!identities.add(List.of(input.kind(), input.logicalName())))
                    throw new IOException("Duplicate provenance input: " + input.logicalName());
                frame(out, input.kind());
                frame(out, input.logicalName());
                out.writeLong(input.byteLength());
                out.write(HEX.parseHex(input.sha256()));
            }
        }
        return bytes.toByteArray();
    }

    private static void frame(DataOutputStream out, String value) throws IOException {
        byte[] bytes = Objects.requireNonNull(value).getBytes(StandardCharsets.UTF_8);
        out.writeInt(bytes.length);
        out.write(bytes);
    }

    static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException(unavailable);
        }
    }

    public static String fingerprint(byte[] bytes) {
        return HEX.formatHex(sha256().digest(bytes));
    }

    private HostManifest() {}
}
