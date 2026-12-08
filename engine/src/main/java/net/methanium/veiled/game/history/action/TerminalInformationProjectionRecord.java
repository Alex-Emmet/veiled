package net.methanium.veiled.game.history.action;

import java.util.Set;
import net.methanium.veiled.game.history.semantics.PassiveEvidenceFact;

public record TerminalInformationProjectionRecord(ActionExecutionId executionId, Set<OmittedOutput> omittedOutputs)
        implements PassiveEvidenceFact {
    public TerminalInformationProjectionRecord {
        omittedOutputs = Set.copyOf(omittedOutputs);
    }

    public enum OmittedOutput {
        LETHAL_ATTEMPTS,
        PROTECTIONS,
        LETHAL_REDIRECTS,
        STATUSES,
        EXECUTIONS,
        RULE_COMMITMENTS,
        UNCLASSIFIED_FACTS,
        ROLE_TRANSFORMS,
        TEAM_CHANGES,
        REVIVALS,
        ROLE_MEMORY,
        ABILITY_MEMORY,
        MATCH_MEMORY,
        NOMINATION_PLACEMENTS,
        SUPPRESSIONS,
        KNOWLEDGE_GRANTS,
        PLAYER_NOTICES,
        PUBLIC_NOTICES
    }
}
