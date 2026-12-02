package net.methanium.veiled.presentation.recap.model;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

public record RecapRow(long rowId, RecapSectionId section, RecapMessage sentence,
        List<RecapMessage> details, Optional<BallotTooltipView> ballot, List<Long> supportingFactIds) {
    public RecapRow {
        Objects.requireNonNull(section); Objects.requireNonNull(sentence);
        details = List.copyOf(details); ballot = Objects.requireNonNull(ballot);
        supportingFactIds = List.copyOf(supportingFactIds);
    }
}
