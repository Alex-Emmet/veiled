package net.methanium.veiled.presentation.recap.model;

import java.util.List;

public record VictoryTitlePlan(String templateId, List<Long> orderedContributionIds,
        List<String> selectedEndingRuleIds, List<Long> supportingFactIds) {
    public VictoryTitlePlan {
        orderedContributionIds = List.copyOf(orderedContributionIds);
        selectedEndingRuleIds = List.copyOf(selectedEndingRuleIds);
        supportingFactIds = List.copyOf(supportingFactIds);
    }
}
