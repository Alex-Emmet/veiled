package net.methanium.veiled.relay;

import java.io.IOException;
import java.nio.file.*;
import java.util.Properties;

public record RelayConfiguration(String bindAddress, int port, Path catalogueRoot,
        int contentWorkers, int contentQueue, int controlPort, int dataPort, int voicePort, int maxRooms, int maxPeers,
        RelayTransportPolicy transportPolicy, boolean tls, String managementAddress, int managementPort) {
    public RelayConfiguration(String bindAddress,int port,Path catalogueRoot,int contentWorkers,int contentQueue,int controlPort,int dataPort,int voicePort,int maxRooms,int maxPeers,
            RelayTransportPolicy transportPolicy) {
        this(bindAddress,port,catalogueRoot,contentWorkers,contentQueue,controlPort,dataPort,voicePort,maxRooms,maxPeers,transportPolicy,false,null,0);
    }
    public RelayConfiguration(String bindAddress, int port, Path catalogueRoot, int contentWorkers, int contentQueue,
            int controlPort, int dataPort, int voicePort, int maxRooms, int maxPeers, RelayTransportPolicy transportPolicy, boolean tls) {
        this(bindAddress, port, catalogueRoot, contentWorkers, contentQueue, controlPort, dataPort, voicePort,
            maxRooms, maxPeers, transportPolicy, tls, null, 0);
    }

    public RelayConfiguration {
        if (bindAddress == null || bindAddress.isBlank() || port <= 0 || port > 65535 || contentWorkers <= 0
                || contentWorkers > 64 || contentQueue <= 0 || contentQueue > 1024) throw new IllegalArgumentException("Invalid relay limits");
        java.util.Objects.requireNonNull(catalogueRoot);
        java.util.Objects.requireNonNull(transportPolicy);
        if (managementAddress == null ? managementPort != 0
                : !(managementAddress.equals("127.0.0.1") || managementAddress.equals("::1"))
                    || managementPort < 1 || managementPort > 65535
                    || managementPort == port || managementPort == controlPort || managementPort == dataPort) {
            throw new IllegalArgumentException("Invalid catalogue management listener");
        }
        if (controlPort < 1 || controlPort > 65535 || dataPort < 1 || dataPort > 65535 || voicePort < 1 || voicePort > 65535
                || maxRooms < 1 || maxRooms > 10_000 || maxPeers < 1 || maxPeers > 1024
                || port == controlPort || port == dataPort || controlPort == dataPort) throw new IllegalArgumentException("Invalid transport limits");
    }

    public RelayConfiguration(String bindAddress, int port, Path catalogueRoot,
            int contentWorkers, int contentQueue, int controlPort, int dataPort, int voicePort, int maxRooms, int maxPeers) {
        this(bindAddress, port, catalogueRoot, contentWorkers, contentQueue,
            controlPort, dataPort, voicePort, maxRooms, maxPeers, RelayTransportPolicy.load(new Properties()));
    }

    public static RelayConfiguration load(Path path) throws IOException {
        Properties values = new Properties();
        try (var reader = Files.newBufferedReader(path)) { values.load(reader); }
        for (String key : values.stringPropertyNames()) {
            if (!java.util.Set.of("bindAddress", "port", "catalogueRoot", "contentWorkers", "contentQueue",
                    "controlPort", "dataPort", "voicePort", "maxRooms", "maxPeers", "tls", "managementAddress", "managementPort").contains(key)
                    && !RelayTransportPolicy.SETTINGS.contains(key)) {
                throw new IOException("Unknown relay setting: " + key);
            }
        }
        try {
            return new RelayConfiguration(required(values, "bindAddress"), Integer.parseInt(required(values, "port")),
                Path.of(required(values, "catalogueRoot")),
                Integer.parseInt(required(values, "contentWorkers")), Integer.parseInt(required(values, "contentQueue")),
                Integer.parseInt(required(values,"controlPort")), Integer.parseInt(required(values,"dataPort")),
                Integer.parseInt(required(values,"voicePort")), Integer.parseInt(required(values,"maxRooms")), Integer.parseInt(required(values,"maxPeers")),
                 RelayTransportPolicy.load(values), tls(values), values.getProperty("managementAddress"),
                 Integer.parseInt(values.getProperty("managementPort", "0")));
        } catch (IllegalArgumentException invalid) { throw new IOException("Invalid relay configuration", invalid); }
    }

    private static boolean tls(Properties values) {
        return switch (values.getProperty("tls", "false").strip()) {
            case "true" -> true;
            case "false" -> false;
            default -> throw new IllegalArgumentException("tls must be true or false");
        };
    }

    private static String required(Properties values, String name) {
        String value = values.getProperty(name);
        if (value == null || value.isBlank()) throw new IllegalArgumentException("Missing setting: " + name);
        return value;
    }
}
