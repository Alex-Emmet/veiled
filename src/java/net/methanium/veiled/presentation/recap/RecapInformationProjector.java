package net.methanium.veiled.presentation.recap;

import net.methanium.veiled.game.knowledge.information.value.*;

import net.methanium.veiled.game.knowledge.information.value.InformationSubject;
import net.methanium.veiled.game.knowledge.information.value.InformationValue;
import net.methanium.veiled.presentation.recap.model.RecapMessage;

/** Source-specific meanings that cannot be expressed by the value's primitive type. */
final class RecapInformationProjector {
    RecapMessage project(InformationValue value, String source, InformationSubject subject, int round) {
        if (source == null) return null;
        if (source.startsWith("collector_copy/")) source = source.substring("collector_copy/".length());
        var subjects = subject.players();
        return switch (source) {
            case "shugenja_info" -> RecapMessage.of("knowledge.veiled.shugenja."
                + (value.booleanValue() ? "clockwise" : "anticlockwise"));
            case "bellkeeper_info" -> RecapMessage.of("knowledge.veiled.bellkeeper." + (value.booleanValue() ? "yes" : "no"));
            case "seamstress_info" -> RecapMessage.of("knowledge.veiled.seamstress." + (value.booleanValue() ? "same" : "different"),
                new RecapMessage.Player(subjects.get(0)), new RecapMessage.Player(subjects.get(1)));
            case "chambermaid_info" -> RecapMessage.of("knowledge.veiled.chambermaid."
                + net.methanium.veiled.presentation.text.InformationText.chambermaidCount(value.integerValue()),
                new RecapMessage.Player(subjects.get(0)), new RecapMessage.Player(subjects.get(1)));
            case "knight_info" -> RecapMessage.of("knowledge.veiled.knight", new RecapMessage.Player(value.players().get(0)),
                new RecapMessage.Player(value.players().get(1)));
            case "noble_info" -> RecapMessage.of("knowledge.veiled.noble", new RecapMessage.Player(value.players().get(0)),
                new RecapMessage.Player(value.players().get(1)), new RecapMessage.Player(value.players().get(2)));
            case "steward_info", "nightwatchman_info", "snitch_identity" -> RecapMessage.of("knowledge.veiled."
                + switch (source) { case "steward_info" -> "steward"; case "nightwatchman_info" -> "nightwatchman"; default -> "snitch_identity"; },
                new RecapMessage.Player(value.player()));
            case "apothecary_info" -> round < 0 ? null : RecapMessage.of("knowledge.veiled.apothecary." + (value.booleanValue() ? "yes" : "no"),
                new RecapMessage.Number(round + 1L), new RecapMessage.Player(subjects.getFirst()));
            case "auditor_info" -> round < 0 ? null : RecapMessage.of("knowledge.veiled.auditor."
                + net.methanium.veiled.game.history.meeting.VoteAuditResult.valueOf(value.textValue().toUpperCase(java.util.Locale.ROOT)).name().toLowerCase(java.util.Locale.ROOT),
                new RecapMessage.Number(round + 1L), new RecapMessage.Player(subjects.getFirst()));
            case "infiltrator_info" -> round < 0 ? null : value.players().isEmpty()
                ? RecapMessage.of("knowledge.veiled.infiltrator.none", new RecapMessage.Number(round + 1L), new RecapMessage.Player(subjects.getFirst()))
                : RecapMessage.of("knowledge.veiled.infiltrator", new RecapMessage.Number(round + 1L), new RecapMessage.Player(subjects.getFirst()),
                    new RecapMessage.Sequence(value.players().stream().map(id -> RecapMessage.of("result.veiled.value.player", new RecapMessage.Player(id))).toList()));
            case "instigator_safe_claims" -> RecapMessage.of("knowledge.veiled.safe_claim." + (value.roleIds().size() == 1 ? "one" : "many"),
                new RecapMessage.Sequence(value.roleIds().stream().map(id -> RecapMessage.of("knowledge.veiled.role_article", new RecapMessage.Role(id))).toList()));
            case "snitch_safe_claims" -> RecapMessage.of("knowledge.veiled.snitch_safe_claim", new RecapMessage.Player(subjects.getFirst()),
                new RecapMessage.Sequence(value.roleIds().stream().map(id -> RecapMessage.of("result.veiled.value.role", new RecapMessage.Role(id))).toList()));
            default -> null;
        };
    }
}
