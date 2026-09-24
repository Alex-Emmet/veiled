package net.methanium.veiled.game.information;

import java.util.List;

public final class GrimoireInformationDomains {
    private GrimoireInformationDomains() {}

    public static InformationDomain plausibleSnapshot() {
        return (session, request) -> List.of(request.trueValue());
    }
}
