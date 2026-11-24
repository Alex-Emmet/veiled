package net.methanium.veiled.game.knowledge.information.domain;

import java.util.List;
import net.methanium.veiled.game.knowledge.information.value.InformationValue;
import net.methanium.veiled.game.mechanics.resolution.ExactWork;

public sealed interface DomainInputs permits LiteralInputs, LookoutInputs, PublicNightDomainInputs, NobleInputs,
        PlayerListInputs, PublicInformationDomains.RegisteredRoleInputs, PublicInformationDomains.JugglerInputs,
        PublicInformationDomains.SageInputs, PublicInformationDomains.StewardInputs, PublicInformationDomains.KnightInputs,
        PublicInformationDomains.RoleHolderInputs, PublicInformationDomains.GoodClaimInputs,
        PublicInformationDomains.CandidateRoleInputs, PublicInformationDomains.DreamerPairInputs,
        PublicBooleanDomains.AnyRegistrationInputs, PublicBooleanDomains.SameTeamInputs,
        PublicBooleanDomains.FortuneTellerInputs, PublicBooleanDomains.NearestEvilInputs,
        RegistrationCountDomains.EvilPlayersInputs, PublicNightActionDomains.ChambermaidInputs, WorldRecipeInputs {
    ExactWork<List<InformationValue>> beginEnumeration();

    default List<InformationValue> enumerate() {
        return beginEnumeration().finish();
    }
}
