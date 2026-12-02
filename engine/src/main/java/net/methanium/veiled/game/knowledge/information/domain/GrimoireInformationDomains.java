package net.methanium.veiled.game.knowledge.information.domain;

import net.methanium.veiled.game.knowledge.information.value.*;

public final class GrimoireInformationDomains {
    private GrimoireInformationDomains() {}

    public static InformationDomain plausibleSnapshot() {
        return InputInformationDomain.resumable((session, request) -> {
            if (request.mechanicalValue().type() != InformationValueType.GRIMOIRE) {
                throw new IllegalArgumentException("Grimoire domain requires GRIMOIRE value");
            }
            return session.grimoire().beginPlausibleCapture(request.mechanicalValue(), request.observer());
        });
    }
}
