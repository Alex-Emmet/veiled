package net.methanium.veiled.game.mechanics.action.mutation;

import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.IntStream;
import net.methanium.veiled.game.knowledge.information.search.DomainSearch;
import net.methanium.veiled.game.knowledge.information.search.ResumableWitness;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.ability.target.TargetInputKind;
import net.methanium.veiled.game.mechanics.ability.target.TargetSearchInputs;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpec;
import net.methanium.veiled.game.mechanics.ability.target.TargetValidationContext;
import net.methanium.veiled.game.mechanics.ability.target.search.TargetCandidateDomain;
import net.methanium.veiled.game.mechanics.ability.target.search.TargetCandidateDomain.ListOrder;
import net.methanium.veiled.game.mechanics.resolution.ExactWork;

public final class MutationTargetSearch {
    private static final int RANDOM_ATTEMPTS = 12;

    private MutationTargetSearch() {}

    public static ExactWork<Optional<AbilityTarget>> begin(TargetValidationContext context, TargetSpec spec,
            TargetSearchInputs inputs, ReplacementAdmissionRule admission) {
        return begin(context, spec, inputs, admission, domain -> domain.beginSample(context.session().random()));
    }

    static ExactWork<Optional<AbilityTarget>> begin(TargetValidationContext context, TargetSpec spec,
            TargetSearchInputs inputs, ReplacementAdmissionRule admission,
            Function<TargetCandidateDomain, ExactWork<AbilityTarget>> sample) {
        if (spec.kind() == TargetInputKind.TEXT && admission == null) return ExactWork.completed(Optional.empty());
        var texts = spec.kind() == TargetInputKind.TEXT ? admission.beginGeneratedText(context)
            : ExactWork.completed(List.<String>of());
        return TargetCandidateDomain.begin(context, spec, inputs::seats, texts)
            .then(domain -> beginSearch(context, domain, sample));
    }

    private static ExactWork<Optional<AbilityTarget>> beginSearch(TargetValidationContext context,
            TargetCandidateDomain domain, Function<TargetCandidateDomain, ExactWork<AbilityTarget>> sample) {
        var rule = context.ability().definition().targetRule();
        var chosen = new AbilityTarget[1];
        return DomainSearch.any(IntStream.range(0, RANDOM_ATTEMPTS).iterator(), ignored ->
            sample.apply(domain).then(target -> target == null ? ExactWork.completed(false)
                : rule.beginValidation(context, target).map(legal -> {
                    if (legal) chosen[0] = target;
                    return legal;
                }))).then(found -> found ? ExactWork.completed(Optional.of(chosen[0]))
                    : ResumableWitness.first(domain.candidates(context.session().random(), false, ListOrder.ORDERED),
                        target -> rule.beginValidation(context, target)).map(witness -> witness.<AbilityTarget>map(Function.identity())));
    }
}
