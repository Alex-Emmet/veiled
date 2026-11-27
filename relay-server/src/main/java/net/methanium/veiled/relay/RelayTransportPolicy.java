package net.methanium.veiled.relay;

import static net.methanium.veiled.hosting.protocol.HostingProtocol.MAX_RELAY_ROOM_PEERS;

import java.util.Properties;
import java.util.Set;

public record RelayTransportPolicy(int leaseSeconds, int attachSeconds, int admissionSeconds,
        int maxRoomPeers, int voicePacketsPerSecond, int globalVoicePacketsPerSecond,
        int createsPerMinute, int lookupsPerMinute, int codeLookupsPerMinute, int joinsPerMinute, int regenerationsPerMinute,
        int controlMutationOutcomes) {
    static final Set<String> SETTINGS = Set.of("leaseSeconds", "attachSeconds", "admissionSeconds",
        "maxRoomPeers", "voicePacketsPerSecond", "globalVoicePacketsPerSecond", "createsPerMinute", "lookupsPerMinute",
        "codeLookupsPerMinute", "joinsPerMinute", "regenerationsPerMinute", "controlMutationOutcomes");

    public RelayTransportPolicy {
        if (leaseSeconds < 20 || leaseSeconds > 300 || attachSeconds < 5 || attachSeconds > 120
                || admissionSeconds < 30 || admissionSeconds > 300
                || maxRoomPeers < 1 || maxRoomPeers > MAX_RELAY_ROOM_PEERS || voicePacketsPerSecond < 1 || voicePacketsPerSecond > 4096
                || globalVoicePacketsPerSecond < voicePacketsPerSecond || globalVoicePacketsPerSecond > 1_000_000
                || controlMutationOutcomes < 16 || controlMutationOutcomes > 4096) {
            throw new IllegalArgumentException("Invalid relay transport policy");
        }
        for (int rate : new int[]{createsPerMinute, lookupsPerMinute, codeLookupsPerMinute, joinsPerMinute, regenerationsPerMinute}) {
            if (rate < 1 || rate > 100_000) throw new IllegalArgumentException("Invalid relay request rate");
        }
    }

    static RelayTransportPolicy load(Properties values) {
        return new RelayTransportPolicy(
            Integer.parseInt(values.getProperty("leaseSeconds", "35")),
            Integer.parseInt(values.getProperty("attachSeconds", "15")),
            Integer.parseInt(values.getProperty("admissionSeconds", "120")),
            Integer.parseInt(values.getProperty("maxRoomPeers", Integer.toString(MAX_RELAY_ROOM_PEERS))),
            Integer.parseInt(values.getProperty("voicePacketsPerSecond", "128")),
            Integer.parseInt(values.getProperty("globalVoicePacketsPerSecond", "4096")),
            Integer.parseInt(values.getProperty("createsPerMinute", "5")),
            Integer.parseInt(values.getProperty("lookupsPerMinute", "120")),
            Integer.parseInt(values.getProperty("codeLookupsPerMinute", "60")),
            Integer.parseInt(values.getProperty("joinsPerMinute", "12")),
            Integer.parseInt(values.getProperty("regenerationsPerMinute", "12")),
            Integer.parseInt(values.getProperty("controlMutationOutcomes", "256")));
    }
}
