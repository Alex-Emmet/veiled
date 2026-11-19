package net.methanium.veiled.hosting.catalogue.release;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;

/** Versioned inputs to world serialization compatibility, not an installed-mod inventory. */
public final class MapContentProfile {
    public static final String PREFIX="veiled-world-content-v1:";
    private MapContentProfile() {}

    public static String fingerprint(Map<String,String> registryEntries,Map<String,String> providers,Map<String,String> behaviorContracts) {
        var inputs=new TreeMap<String,String>();
        for (var entry:registryEntries.entrySet()) {
            String[] key=entry.getKey().split("/",2);
            if (key.length!=2 || !key[1].matches("[a-z0-9_.-]+:[a-z0-9/._-]+")) throw new IllegalArgumentException("Invalid content identity");
            String namespace=key[1].substring(0,key[1].indexOf(':'));
            String provider=providers.get(namespace);
            if (provider==null) throw new IllegalArgumentException("No content provider for namespace " + namespace);
            inputs.put("registry/"+entry.getKey(),entry.getValue());
            inputs.put("provider/"+namespace,provider);
        }
        behaviorContracts.forEach((id,contract) -> inputs.put("behavior/"+id,contract));
        try {
            var digest=MessageDigest.getInstance("SHA-256");
            digest.update(PREFIX.getBytes(StandardCharsets.UTF_8));
            for (var entry:inputs.entrySet()) {
                // Length prefixes prevent separators in a provider version or property value from aliasing another input.
                for (String value:List.of(entry.getKey(),entry.getValue())) {
                    byte[] bytes=value.getBytes(StandardCharsets.UTF_8);
                    digest.update(java.nio.ByteBuffer.allocate(Integer.BYTES).putInt(bytes.length).array());
                    digest.update(bytes);
                }
            }
            return PREFIX+HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }
}
