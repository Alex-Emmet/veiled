package net.methanium.veiled.hosting.protocol.session;

import net.methanium.veiled.hosting.protocol.admission.JoinRoute;

public record Compatibility(String minecraftVersion, String veiledWireContract, String contentContract,
        String voiceContract, String relayContract) {
    public Compatibility {
        for (String value : new String[] {minecraftVersion, veiledWireContract, contentContract, voiceContract, relayContract}) {
            if (value == null || value.isBlank() || value.length() > 128
                    || value.codePoints().anyMatch(Character::isISOControl)) {
                throw new IllegalArgumentException("Invalid compatibility contract");
            }
        }
    }

    public boolean accepts(Compatibility offered, JoinRoute route) {
        return offered != null && minecraftVersion.equals(offered.minecraftVersion)
            && veiledWireContract.equals(offered.veiledWireContract)
            && contentContract.equals(offered.contentContract) && voiceContract.equals(offered.voiceContract)
            && (route == JoinRoute.DIRECT_LAN || relayContract.equals(offered.relayContract));
    }
}
