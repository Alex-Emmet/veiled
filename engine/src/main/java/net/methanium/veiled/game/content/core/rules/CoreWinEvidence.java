package net.methanium.veiled.game.content.core.rules;

import net.methanium.veiled.game.mechanics.win.evidence.*;

import net.methanium.veiled.game.content.core.abilities.policy.DevourerTargets;


import net.methanium.veiled.game.content.core.roles.state.CoreMemoryKeys;

import net.methanium.veiled.game.history.RecordedFact;
import net.methanium.veiled.game.history.information.RegistrationCheckRecord;
import net.methanium.veiled.game.history.life.ExecutionRecord;

import java.util.ArrayList;
import java.util.Objects;
import java.util.UUID;
import net.methanium.veiled.game.history.*;
import net.methanium.veiled.game.mechanics.win.evidence.WinEvidenceProvider;

public final class CoreWinEvidence {
    private CoreWinEvidence() {}
    public static java.util.Map<String, WinEvidenceProvider> declarations() {
        var providers = new java.util.LinkedHashMap<String, WinEvidenceProvider>();
        for (String id : java.util.List.of("hunter_trophies", "devourer_threshold", "turncoat_execution",
                "prosecutor_execution", "demagogue_executions", "saint_executed", "martyr_executed",
                "goblin_execution", "good_twin_executed", "mastermind_execution", "heretic_execution", "klutz_chose_evil"))
            providers.put(id, CoreWinEvidence::evidence);
        return java.util.Map.copyOf(providers);
    }
    private static WinEvidenceProvider.Contribution evidence(WinEvidenceProvider.Context context) {
        var session = context.session(); var claim = context.claim(); var facts = context.facts();
        UUID target = context.committed().target(); String namedRole = context.committed().namedRole();
        Long quantity = context.committed().quantity();
        var support = new ArrayList<>(context.committed().supportingFacts());
        var owner = claim.owner() == null ? null : session.findPlayer(claim.owner());
        if (owner != null && owner.role() != null) {
            switch (claim.ruleId()) {
                case "hunter_trophies" -> quantity = (long) session.memory().getOrDefault(CoreMemoryKeys.HUNTER_TROPHIES, 0);
                case "devourer_threshold" -> quantity = DevourerTargets.livingDevouredBy(session, owner);
                case "turncoat_execution" -> target = owner.role().memory().get(CoreMemoryKeys.TURNCOAT_TARGET).orElse(null);
                case "prosecutor_execution" -> target = owner.role().memory().get(CoreMemoryKeys.PROSECUTOR_TARGET).orElse(target);
                case "demagogue_executions" -> {
                    var progress = owner.role().memory().getOrDefault(CoreMemoryKeys.DEMAGOGUE_PROGRESS,
                        net.methanium.veiled.game.content.core.roles.state.DemagogueProgress.empty());
                    quantity = (long) progress.count();
                    for (var fact : facts) if (fact.value() instanceof ExecutionRecord execution && execution.died()
                            && progress.executedPlayers().contains(execution.player())) target = execution.player();
                }
                default -> { }
            }
        }
        if (claim.ruleId().equals("saint_executed") || claim.ruleId().equals("martyr_executed")
                || claim.ruleId().equals("goblin_execution") || claim.ruleId().equals("good_twin_executed")) target = claim.owner();
        if (claim.ruleId().equals("mastermind_execution")) {
            for (var fact : facts) if (fact.value() instanceof ExecutionRecord execution && execution.died()
                    && execution.round() == session.round()) { target = execution.player(); support.add(fact.id()); }
        }
        // Use the qualifying committed episode or latest terminal execution after revival.
        RecordedFact<?> terminalExecution = null;
        for (var fact : facts) {
            if (fact.value() instanceof ExecutionRecord execution && execution.died() && Objects.equals(execution.player(), target)
                    && (support.isEmpty() || support.contains(fact.id()))) terminalExecution = fact;
            if (fact.value() instanceof RegistrationCheckRecord check && Objects.equals(check.actor(), claim.owner())
                    && (claim.ruleId().equals("heretic_execution") || claim.ruleId().equals("klutz_chose_evil"))
                    && (check.abilityId().equals("heretic_name_role") || check.abilityId().equals("klutz_choice"))
                    && (target == null || check.subject().equals(target))) {
                target = check.subject(); namedRole = check.resolution().registeredIdentity().roleId(); support.add(fact.id());
            }
        }
        if (terminalExecution != null) {
            support.add(terminalExecution.id());
            if (claim.ruleId().equals("martyr_executed")) quantity = (long) ((ExecutionRecord) terminalExecution.value()).round();
        }
        return new WinEvidenceProvider.Contribution(target, namedRole, quantity, support.stream().distinct().toList());
    }
}
