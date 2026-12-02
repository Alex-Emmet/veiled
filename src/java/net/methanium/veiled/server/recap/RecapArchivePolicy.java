package net.methanium.veiled.server.recap;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Properties;
import net.methanium.veiled.network.recap.RecapProtocol;

record RecapArchivePolicy(long diskBytes, long maxAgeMillis) {
    static final RecapArchivePolicy DEFAULT = new RecapArchivePolicy(8L * RecapProtocol.LIMITS.maxTotalBytes(), 0);

    RecapArchivePolicy {
        if (diskBytes <= 0 || maxAgeMillis < 0) throw new IllegalArgumentException("Invalid recap archive retention");
    }

    static RecapArchivePolicy load(Path file) throws IOException {
        if (!Files.exists(file)) return DEFAULT;
        var properties = new Properties();
        try (var reader = Files.newBufferedReader(file)) {
            properties.load(reader);
        }
        long bytes = Long.parseLong(properties.getProperty("retainedDiskBytes", Long.toString(DEFAULT.diskBytes())));
        long hours = Long.parseLong(properties.getProperty("retainedAgeHours", "0"));
        return new RecapArchivePolicy(bytes, Duration.ofHours(hours).toMillis());
    }
}
