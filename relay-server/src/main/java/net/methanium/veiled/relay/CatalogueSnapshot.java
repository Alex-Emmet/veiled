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
    private static final int PAGE_FAMILIES = 16;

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
    record Page(Index index, String nextCursor) {}

    private final Index families;
    private final List<MapFamily> orderedFamilies;
    private final Map<String, MapFamily> familiesByRelease;
    private final Profile unfiltered;
    private final Profile empty;
    private final Map<String, Profile> profiles;
    private final CatalogueSnapshot historical;
    private final long encodedBytes;

    CatalogueSnapshot(List<MapFamily> families, List<MapRelease> releases) throws IOException {
        this(families, releases, true);
    }

    private CatalogueSnapshot(List<MapFamily> families, List<MapRelease> releases, boolean includeHistorical) throws IOException {
        var entries = new LinkedHashMap<String, MapRelease>();
        var compatibility = new LinkedHashMap<String, List<MapRelease>>();
        for (var release : releases) {
            if (entries.putIfAbsent(release.releaseId(), release) != null) throw new IOException("Duplicate release identity");
            String key = StrictJson.GSON.toJson(release.compatibility());
            compatibility.computeIfAbsent(key, ignored -> new ArrayList<>()).add(release);
        }

        var indexedFamilies = new LinkedHashMap<String, MapFamily>();
        for (var family : families) {
            for (var indexed : family.releases()) {
                var release = indexed.release();
                if (indexedFamilies.putIfAbsent(release.releaseId(), family) != null
                        || !release.equals(entries.get(release.releaseId()))) {
                    throw new IOException("Inconsistent family release identity");
                }
            }
        }

        orderedFamilies = List.copyOf(families);
        familiesByRelease = Map.copyOf(indexedFamilies);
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
        historical = includeHistorical && releases.stream().anyMatch(release -> release.wireVersion() == 3)
            ? historical(families, releases) : this;
        encodedBytes = bytes + (historical == this ? 0 : historical.encodedBytes);
        if (encodedBytes > MAX_ENCODED_BYTES) throw new IOException("Catalogue snapshot byte limit");
    }

    CatalogueSnapshot historical() { return historical; }

    private static CatalogueSnapshot historical(List<MapFamily> families, List<MapRelease> releases) throws IOException {
        var olderFamilies = new ArrayList<MapFamily>();
        for (var family : families) {
            var legacy = family.releases().stream().filter(indexed -> indexed.release().wireVersion() < 3).toList();
            if (!legacy.isEmpty()) olderFamilies.add(new MapFamily(family.key(), family.displayName(), legacy));
        }
        var olderReleases = releases.stream().filter(release -> release.wireVersion() < 3).toList();
        return new CatalogueSnapshot(olderFamilies, olderReleases, false);
    }

    Index families() { return families; }

    Page familyPage(String cursor) throws IOException {
        String snapshot = families.etag().substring(1, families.etag().length() - 1);
        int offset = 0;
        if (cursor != null) {
            if (!cursor.matches("[a-f0-9]{64}\\.[0-9]{1,10}")) throw new IllegalArgumentException("Invalid catalogue cursor");
            if (!cursor.startsWith(snapshot + ".")) return null;
            offset = Integer.parseInt(cursor.substring(65));
            if (offset <= 0 || offset >= orderedFamilies.size() || offset % PAGE_FAMILIES != 0)
                throw new IllegalArgumentException("Invalid catalogue cursor offset");
        }
        int end = offset + Math.min(PAGE_FAMILIES, orderedFamilies.size() - offset);
        var index = new Index(CatalogueIndexEncoding.families(orderedFamilies.subList(offset, end)));
        return new Page(index, end == orderedFamilies.size() ? null : snapshot + "." + end);
    }

    Index familyForRelease(String releaseId) throws IOException {
        var family = familiesByRelease.get(releaseId);
        return family == null ? null : new Index(CatalogueIndexEncoding.families(List.of(family)));
    }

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
