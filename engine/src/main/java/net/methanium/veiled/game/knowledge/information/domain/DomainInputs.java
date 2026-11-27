package net.methanium.veiled.game.knowledge.information.domain;

import java.util.List;
import java.util.function.Function;
import net.methanium.veiled.game.knowledge.information.search.DomainSearch;
import net.methanium.veiled.game.knowledge.information.value.InformationValue;
import net.methanium.veiled.game.mechanics.resolution.ExactWork;

public sealed interface DomainInputs permits LiteralInputs, PublicNightDomainInputs, PlayerListInputs,
        PublicInformationDomains.JugglerInputs,
        PublicBooleanDomains.AnyRegistrationInputs, PublicBooleanDomains.SameTeamInputs,
        PublicBooleanDomains.FortuneTellerInputs, PublicBooleanDomains.NearestEvilInputs,
        RegistrationCountDomains.EvilPlayersInputs, PublicNightActionDomains.ChambermaidInputs, WorldRecipeInputs,
        DomainInputs.Streaming {
    ExactWork<List<InformationValue>> beginEnumeration();

    default ExactWork<Void> beginVisit(Function<InformationValue, ExactWork<Void>> visitor) {
        return beginEnumeration().then(values -> DomainSearch.visit(values.iterator(), visitor));
    }

    default ExactWork<Void> beginVisit(InformationCandidateStore store,
            Function<InformationValue, ExactWork<Void>> visitor) {
        return beginVisit(visitor);
    }

    default List<InformationValue> enumerate() {
        return beginEnumeration().finishBlocking();
    }

    sealed interface Streaming extends DomainInputs permits CopiedPacketInputs, LookoutInputs, NobleInputs,
            PublicInformationDomains.RegisteredRoleInputs, PublicInformationDomains.SageInputs,
            PublicInformationDomains.StewardInputs, PublicInformationDomains.KnightInputs,
            PublicInformationDomains.RoleHolderInputs, PublicInformationDomains.GoodClaimInputs,
            PublicInformationDomains.CandidateRoleInputs, PublicInformationDomains.DreamerPairInputs {
        @Override
        ExactWork<Void> beginVisit(Function<InformationValue, ExactWork<Void>> visitor);

        @Override
        default ExactWork<List<InformationValue>> beginEnumeration() {
            return DomainSearch.collect(this::beginVisit);
        }
    }
}
