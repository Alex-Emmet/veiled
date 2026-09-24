package net.methanium.veiled.game.action;

import java.util.ArrayList;
import java.util.List;

public final class ResolutionAccumulator {
    private boolean forceUnreliableInformation;
    private final List<LethalAttempt>
        lethalAttempts = new ArrayList<>();

    private final List<ProtectionEffect>
        protections = new ArrayList<>();

    private final List<ObservationRequest>
        observations = new ArrayList<>();

    private final List<StatusApplication>
        statusApplications = new ArrayList<>();

    private final List<KnowledgeGrant>
        knowledgeGrants = new ArrayList<>();
    private final List<ExecutionEffect> executions = new ArrayList<>();
    private final List<RoleTransformEffect> transformations = new ArrayList<>();
    private final List<ReviveEffect> revivals = new ArrayList<>();
    private final List<StatusRemoval> statusRemovals = new ArrayList<>();
    private final List<RoleMemoryEffect> roleMemoryEffects = new ArrayList<>();
    private final List<RoleMemorySetEffect> roleMemorySets = new ArrayList<>();
    private final List<RoleMemoryRemoveEffect> roleMemoryRemovals = new ArrayList<>();
    private final List<AbilityMemoryEffect> abilityMemoryEffects = new ArrayList<>();
    private final List<NominationPlacementEffect> nominationPlacementEffects = new ArrayList<>();

    public void lethal(
        LethalAttempt attempt
    ) {
        lethalAttempts.add(attempt);
    }

    public void protect(
        ProtectionEffect effect
    ) {
        protections.add(effect);
    }

    public void observe(
        ObservationRequest request
    ) {
        observations.add(request);
    }

    public void status(StatusApplication application) {
        statusApplications.add(application);
    }

    public void knowledge(KnowledgeGrant grant) {
        knowledgeGrants.add(grant);
    }

    public void execution(ExecutionEffect effect) { executions.add(effect); }
    public void transform(RoleTransformEffect effect) { transformations.add(effect); }
    public void revive(ReviveEffect effect) { revivals.add(effect); }
    public void removeStatus(StatusRemoval removal) { statusRemovals.add(removal); }
    public void roleMemory(RoleMemoryEffect effect) { roleMemoryEffects.add(effect); }
    public void setRoleMemory(RoleMemorySetEffect effect) { roleMemorySets.add(effect); }
    public void removeRoleMemory(RoleMemoryRemoveEffect effect) { roleMemoryRemovals.add(effect); }
    public void abilityMemory(AbilityMemoryEffect effect) { abilityMemoryEffects.add(effect); }
    public void nominationPlacement(NominationPlacementEffect effect) { nominationPlacementEffects.add(effect); }
    public void forceUnreliableInformation() { forceUnreliableInformation = true; }
    public boolean unreliableInformationForced() { return forceUnreliableInformation; }
    public boolean hasWorldEffects() {
        return !lethalAttempts.isEmpty() || !protections.isEmpty() || !statusApplications.isEmpty()
            || !knowledgeGrants.isEmpty() || !executions.isEmpty() || !transformations.isEmpty()
            || !revivals.isEmpty() || !statusRemovals.isEmpty() || !nominationPlacementEffects.isEmpty();
    }

    public boolean hasUnsafeMechanicalEffects() { return hasWorldEffects(); }

    public boolean hasNonObservationEffects() { return hasWorldEffects(); }

    public void merge(ResolutionAccumulator other) {
        lethalAttempts.addAll(other.lethalAttempts);
        protections.addAll(other.protections);
        observations.addAll(other.observations);
        statusApplications.addAll(other.statusApplications);
        knowledgeGrants.addAll(other.knowledgeGrants);
        executions.addAll(other.executions);
        transformations.addAll(other.transformations);
        revivals.addAll(other.revivals);
        statusRemovals.addAll(other.statusRemovals);
        roleMemoryEffects.addAll(other.roleMemoryEffects);
        roleMemorySets.addAll(other.roleMemorySets);
        roleMemoryRemovals.addAll(other.roleMemoryRemovals);
        abilityMemoryEffects.addAll(other.abilityMemoryEffects);
        nominationPlacementEffects.addAll(other.nominationPlacementEffects);
        forceUnreliableInformation |= other.forceUnreliableInformation;
    }

    public List<LethalAttempt>
    lethalAttempts() {
        return List.copyOf(lethalAttempts);
    }

    public List<ProtectionEffect>
    protections() {
        return List.copyOf(protections);
    }

    public List<ObservationRequest>
    observations() {
        return List.copyOf(observations);
    }

    public List<StatusApplication> statusApplications() {
        return List.copyOf(statusApplications);
    }

    public List<KnowledgeGrant> knowledgeGrants() {
        return List.copyOf(knowledgeGrants);
    }

    public List<ExecutionEffect> executions() { return List.copyOf(executions); }
    public List<RoleTransformEffect> transformations() { return List.copyOf(transformations); }
    public List<ReviveEffect> revivals() { return List.copyOf(revivals); }
    public List<StatusRemoval> statusRemovals() { return List.copyOf(statusRemovals); }
    public List<RoleMemoryEffect> roleMemoryEffects() { return List.copyOf(roleMemoryEffects); }
    public List<RoleMemorySetEffect> roleMemorySets() { return List.copyOf(roleMemorySets); }
    public List<RoleMemoryRemoveEffect> roleMemoryRemovals() { return List.copyOf(roleMemoryRemovals); }
    public List<AbilityMemoryEffect> abilityMemoryEffects() { return List.copyOf(abilityMemoryEffects); }
    public List<NominationPlacementEffect> nominationPlacementEffects() { return List.copyOf(nominationPlacementEffects); }
}
