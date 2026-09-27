package net.methanium.veiled.game.information;

import net.methanium.veiled.game.action.ObservationRequest;
import net.methanium.veiled.game.action.ResolutionAccumulator;
import net.methanium.veiled.game.action.ResolutionContext;

public final class InformationSafety {
    private InformationSafety() {}

    public static boolean observeIfAmbiguous(ResolutionContext context, ResolutionAccumulator effects,
            ObservationRequest request) {
        if (!request.domain().hasAlternative(context.session(), request)) {
            context.session().audit("information_skipped", "ability="
                + context.ability().definition().id() + ",reason=singleton_domain");
            return false;
        }
        effects.observe(request);
        return true;
    }
}
