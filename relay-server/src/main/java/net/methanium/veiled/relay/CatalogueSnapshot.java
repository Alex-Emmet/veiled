package net.methanium.veiled.relay;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.hosting.catalogue.release.MapFamily;
import net.methanium.veiled.hosting.catalogue.release.MapRelease;

final class CatalogueSnapshot {
    private static final long MAX_ENCODED_BYTES = 64L * 1024 * 1024;

    static final class Index {
        private final byte[] bytes;
        private final String etag;

        private Index(byte[] encoded) {
            bytes = encoded.clone();
            etag = "\"" + PackageHashes.sha256(bytes) + "\"";
        }

        String etag() { return etag; }
        ByteBuf body() { return Unpooled.wrappedBuffer(bytes).asReadOnly(); }
    }

    private record Profile(Index legacy, Index current) {}

    private final Index families;
    private final Profile unfiltered;
    private final Profile empty;
    private final Map<String, Profile> profiles;

    CatalogueSnapshot(List<MapFamily> families, List<MapRelease> releases) throws IOException {
        var entries = new LinkedHashMap<String, MapRelease>();
        var compatibility = new LinkedHashMap<String, List<MapRelease>>();
        for (var release : releases) {
            if (entries.putIfAbsent(release.releaseId(), release) != null) throw new IOException("Duplicate release identity");
            String key = StrictJson.GSON.toJson(release.compatibility());
            compatibility.computeIfAbsent(key, ignored -> new ArrayList<>()).add(release);
        }

        var indexedIds = new java.util.HashSet<String>();
        for (var family : families) {
            for (var indexed : family.releases()) {
                var release = indexed.release();
                if (!indexedIds.add(release.releaseId()) || !release.equals(entries.get(release.releaseId()))) {
                    throw new IOException("Inconsistent family release identity");
                }
            }
        }

        this.families = new Index(CatalogueIndexEncoding.families(families));
        unfiltered = encodeProfile(releases);
        empty = encodeProfile(List.of());
        long bytes = this.families.bytes.length + size(unfiltered) + size(empty);
        var groups = new LinkedHashMap<String, Profile>();
        for (var entry : compatibility.entrySet()) {
            var profile = encodeProfile(entry.getValue());
            bytes += size(profile) + (long) entry.getKey().length() * Character.BYTES;
            if (bytes > MAX_ENCODED_BYTES) throw new IOException("Catalogue snapshot byte limit");
            groups.put(entry.getKey(), profile);
        }
        profiles = Map.copyOf(groups);
    }

    Index families() { return families; }

    Index releases(boolean legacy, String compatibility) {
        var profile = compatibility == null ? unfiltered : profiles.getOrDefault(compatibility, empty);
        return legacy ? profile.legacy() : profile.current();
    }

    byte[] familyBytes() { return families.bytes.clone(); }
    byte[] releaseBytes() { return unfiltered.current().bytes.clone(); }

    private static Profile encodeProfile(List<MapRelease> releases) throws IOException {
        var legacy = releases.stream().filter(release -> release.wireVersion() == 1).toList();
        var current = new Index(CatalogueIndexEncoding.releases(releases));
        return new Profile(legacy.size() == releases.size() ? current : new Index(CatalogueIndexEncoding.releases(legacy)), current);
    }

    private static long size(Profile profile) {
        return (long) profile.current().bytes.length + (profile.current() == profile.legacy() ? 0 : profile.legacy().bytes.length);
    }
}
