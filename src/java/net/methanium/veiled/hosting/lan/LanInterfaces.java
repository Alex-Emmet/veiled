package net.methanium.veiled.hosting.lan;

import java.net.*;
import java.util.*;

final class LanInterfaces {
    private LanInterfaces() {}
    static List<NetworkInterface> ipv4() throws SocketException {
        var result=new ArrayList<NetworkInterface>();
        var networks=NetworkInterface.getNetworkInterfaces();
        if (networks==null) return List.of();
        for (var network : Collections.list(networks)) {
            if (network.isUp() && network.supportsMulticast() && Collections.list(network.getInetAddresses()).stream().anyMatch(Inet4Address.class::isInstance)) result.add(network);
        }
        return List.copyOf(result);
    }
}
