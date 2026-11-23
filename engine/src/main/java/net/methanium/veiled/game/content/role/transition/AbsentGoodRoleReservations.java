package net.methanium.veiled.game.content.role.transition;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;
import net.methanium.veiled.game.content.ContentCatalog;
import net.methanium.veiled.game.content.core.roles.policies.CoreRoleParameters;
import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.game.content.role.definition.RoleDefinition;
import net.methanium.veiled.game.content.role.definition.Team;
import net.methanium.veiled.game.content.role.roster.model.RoleRoster;
import net.methanium.veiled.game.content.role.roster.model.RosterConfiguration;
import net.methanium.veiled.game.content.role.setup.RoleSetupConstraintContext;
import net.methanium.veiled.game.content.role.setup.RoleSetupConstraints;
import net.methanium.veiled.game.session.random.GameRandom;
import net.methanium.veiled.game.session.random.RandomDomain;
import net.methanium.veiled.game.session.state.GameSession;

public final class AbsentGoodRoleReservations {
    private static final String STARTUP = "startup";

    private final GameSession session;
    private final Map<ReservationSlot, String> assignments = new HashMap<>();
    private final Map<String, ReservationSlot> roleOwners = new HashMap<>();
    private final Map<ClaimEntitlement, ClaimBundle> bundles = new LinkedHashMap<>();
    private final Set<ClaimEntitlement> delivered = new HashSet<>();
    private long revision;
    private boolean startupPlanned;

    public AbsentGoodRoleReservations(GameSession session) { this.session = session; }

    private record Recipient(UUID id, RoleDefinition role) {}

    private record AllocationInput(RosterConfiguration configuration, RoleRoster roster, ContentCatalog content,
            List<Recipient> appearances, String issuance, List<ClaimEntitlement> claims, Set<String> excluded,
            Set<String> reserved) {}

    public static ClaimEntitlement startingPrimary(UUID recipient) {
        return new ClaimEntitlement(recipient, ClaimPurpose.PRIMARY, STARTUP);
    }

    public static ClaimEntitlement startingSnitch(UUID recipient) {
        return new ClaimEntitlement(recipient, ClaimPurpose.SNITCH, STARTUP);
    }

    public static boolean grantsPrimary(RoleDefinition role) {
        return role.id().equals("lunatic") || role.archetype() == RoleArchetype.INSTIGATOR;
    }

    public static long minimumExclusiveSlots(List<RoleDefinition> selected, int unfilledInstigators) {
        long appearances = selected.stream().filter(AbsentGoodRoleReservations::hasAppearance).count();
        long primary = selected.stream().filter(AbsentGoodRoleReservations::grantsPrimary).count() + unfilledInstigators;
        return appearances + primary * CoreRoleParameters.INSTIGATOR_SAFE_CLAIM_COUNT;
    }

    private static boolean hasAppearance(RoleDefinition role) {
        return role.id().equals("drunk") || role.id().equals("mummer");
    }

    private static AllocationInput startup(RosterConfiguration configuration, RoleRoster roster, ContentCatalog content,
            List<Recipient> recipients) {
        var appearances = recipients.stream().filter(recipient -> hasAppearance(recipient.role())).toList();
        var claims = new ArrayList<ClaimEntitlement>();
        for (var recipient : recipients) {
            if (grantsPrimary(recipient.role())) claims.add(startingPrimary(recipient.id()));
            if (roster.containsRole("snitch") && recipient.role().archetype() == RoleArchetype.ACCOMPLICE)
                claims.add(startingSnitch(recipient.id()));
        }
        return new AllocationInput(configuration, roster, content, appearances, STARTUP,
            List.copyOf(claims), Set.of(), Set.of());
    }

    public static Optional<String> preflightError(RosterConfiguration configuration, RoleRoster roster, ContentCatalog content) {
        var roles = roster.selectedRoles();
        var recipients = IntStream.range(0, roles.size())
            .mapToObj(index -> new Recipient(new UUID(0, index), roles.get(index))).toList();
        try {
            prepare(startup(configuration, roster, content, recipients), null, 0);
            return Optional.empty();
        } catch (RoleAcquisitionService.AcquisitionRejected unavailable) {
            return Optional.of(unavailable.reason().equals("SNITCH_CLAIMS_UNAVAILABLE")
                ? "Not enough absent Good roles for Snitch claims after reserving apparent identities."
                : "Absent Villager identities cannot be reserved disjointly for apparent roles and safe claims.");
        }
    }

    public static boolean feasible(RosterConfiguration configuration, RoleRoster roster, ContentCatalog content) {
        return preflightError(configuration, roster, content).isEmpty();
    }

    public void initialize() {
        if (startupPlanned) return;
        var recipients = session.playersBySeat().stream()
            .map(player -> new Recipient(player.id(), player.role().definition())).toList();
        commit(prepare(startup(session.rosterConfiguration(), session.roster(), session.content(), recipients),
            session.random(RandomDomain.ABSENT_ROLE_ALLOCATION), revision));
        startupPlanned = true;
    }

    public PreparedReservations prepareAcquisition(UUID owner, String issuance, RoleDefinition replacement,
            RoleDefinition apparent, boolean reserveAppearance, boolean primary, boolean snitch, GameRandom random) {
        var excluded = new HashSet<String>();
        excluded.add(replacement.id());
        excluded.add(apparent.id());
        for (var player : session.playersBySeat()) {
            if (player.role() == null) continue;
            excluded.add(player.role().definition().id());
            excluded.add(player.role().apparentDefinition().id());
        }
        var claims = new ArrayList<ClaimEntitlement>();
        var existing = primary ? reusablePrimary(owner, excluded) : null;
        if (primary && existing == null) claims.add(new ClaimEntitlement(owner, ClaimPurpose.PRIMARY, issuance));
        if (snitch) for (var recipient : session.playersBySeat()) {
            if (recipient.role().startingDefinition().archetype() == RoleArchetype.ACCOMPLICE)
                claims.add(new ClaimEntitlement(recipient.id(), ClaimPurpose.SNITCH, issuance));
        }
        var input = new AllocationInput(session.rosterConfiguration(), session.roster(), session.content(),
            reserveAppearance ? List.of(new Recipient(owner, replacement)) : List.of(), issuance,
            List.copyOf(claims), Set.copyOf(excluded), Set.copyOf(roleOwners.keySet()));
        var plan = prepare(input, random, revision);
        if (existing == null) return plan;
        var plannedBundles = new HashMap<>(plan.bundles());
        plannedBundles.put(existing.entitlement(), existing);
        return new PreparedReservations(revision, plan.assignments(), plannedBundles);
    }

    private ClaimBundle reusablePrimary(UUID owner, Set<String> excluded) {
        return bundles.values().stream().filter(bundle -> bundle.entitlement().recipient().equals(owner)
            && bundle.entitlement().purpose() == ClaimPurpose.PRIMARY
            && bundle.roleIds().stream().noneMatch(excluded::contains)).findFirst().orElse(null);
    }

    private static PreparedReservations prepare(AllocationInput input, GameRandom random, long revision) {
        var absent = input.configuration().possibleRoleIds().stream().sorted().map(input.content()::role)
            .filter(role -> role.team() == Team.GOOD && !input.roster().containsRole(role.id()) && !input.excluded().contains(role.id()))
            .toList();
        var exclusive = absent.stream().filter(role -> role.archetype() == RoleArchetype.VILLAGER && !input.reserved().contains(role.id()))
            .toList();
        var requests = new ArrayList<ReservationRequest>();
        for (var appearance : input.appearances()) {
            var context = new RoleSetupConstraintContext(appearance.role(), input.configuration(), input.roster(), input.content());
            requests.add(new ReservationRequest(appearanceSlot(appearance.id(), input.issuance()), exclusive.stream()
                .filter(role -> RoleSetupConstraints.canAppearAs(context, role)).map(RoleDefinition::id).toList()));
        }
        var primaryCandidates = exclusive.stream().map(RoleDefinition::id).toList();
        for (var entitlement : input.claims()) {
            if (entitlement.purpose() == ClaimPurpose.PRIMARY) {
                for (int index = 0; index < CoreRoleParameters.INSTIGATOR_SAFE_CLAIM_COUNT; index++)
                    requests.add(new ReservationRequest(claimSlot(entitlement, index), primaryCandidates));
            }
        }
        var candidates = new LinkedHashMap<ReservationSlot, List<String>>();
        for (var request : requests) {
            var choices = random == null ? request.candidates() : random.shuffled(request.candidates());
            if (candidates.putIfAbsent(request.slot(), choices) != null)
                throw new IllegalArgumentException("Duplicate reservation slot: " + request.slot());
        }
        var owners = new HashMap<String, ReservationSlot>();
        var prepared = new HashMap<ReservationSlot, String>();
        for (var slot : candidates.keySet()) {
            if (!augment(slot, candidates, owners, prepared, new HashSet<>()))
                throw new RoleAcquisitionService.AcquisitionRejected(slot.purpose() == ReservationPurpose.APPARENT_IDENTITY
                    ? "APPARENT_IDENTITY_UNAVAILABLE" : "SAFE_CLAIMS_UNAVAILABLE");
        }
        var apparentRoles = new HashSet<String>();
        for (var appearance : input.appearances()) apparentRoles.add(prepared.get(appearanceSlot(appearance.id(), input.issuance())));
        var snitchRoles = absent.stream().map(RoleDefinition::id).filter(id -> !apparentRoles.contains(id)).toList();
        var bundles = new HashMap<ClaimEntitlement, ClaimBundle>();
        for (var entitlement : input.claims()) {
            List<String> roles;
            if (entitlement.purpose() == ClaimPurpose.SNITCH) {
                int count = CoreRoleParameters.SNITCH_SAFE_CLAIM_COUNT;
                if (snitchRoles.size() < count) throw new RoleAcquisitionService.AcquisitionRejected("SNITCH_CLAIMS_UNAVAILABLE");
                roles = (random == null ? snitchRoles : random.shuffled(snitchRoles)).subList(0, count);
            } else {
                roles = IntStream.range(0, CoreRoleParameters.INSTIGATOR_SAFE_CLAIM_COUNT)
                    .mapToObj(index -> prepared.get(claimSlot(entitlement, index))).toList();
            }
            bundles.put(entitlement, new ClaimBundle(entitlement, roles));
        }
        return new PreparedReservations(revision, prepared, bundles);
    }

    private static boolean augment(ReservationSlot slot, Map<ReservationSlot, List<String>> candidates,
            Map<String, ReservationSlot> owners, Map<ReservationSlot, String> assignments, Set<String> visited) {
        for (var role : candidates.get(slot)) {
            if (!visited.add(role)) continue;
            var previous = owners.get(role);
            if (previous != null && !augment(previous, candidates, owners, assignments, visited)) continue;
            owners.put(role, slot);
            assignments.put(slot, role);
            return true;
        }
        return false;
    }

    public boolean current(PreparedReservations plan) {
        return plan.revision() == revision;
    }

    public void commit(PreparedReservations plan) {
        if (!current(plan)) throw new IllegalStateException("Absent role reservations changed");
        var newRoles = new HashSet<String>();
        for (var entry : plan.assignments().entrySet()) {
            var slot = entry.getKey();
            var role = entry.getValue();
            if (!session.content().roles().containsKey(role) || !newRoles.add(role)
                    || (assignments.containsKey(slot) && !role.equals(assignments.get(slot)))
                    || (roleOwners.containsKey(role) && !slot.equals(roleOwners.get(role))))
                throw new IllegalStateException("Conflicting absent role reservation");
        }
        for (var entry : plan.bundles().entrySet()) {
            var entitlement = entry.getKey();
            var bundle = entry.getValue();
            if (!entitlement.equals(bundle.entitlement())
                    || (bundles.containsKey(entitlement) && !bundle.equals(bundles.get(entitlement)))
                    || !session.content().roles().keySet().containsAll(bundle.roleIds()))
                throw new IllegalStateException("Conflicting claim bundle");
        }
        if (assignments.entrySet().containsAll(plan.assignments().entrySet())
                && bundles.entrySet().containsAll(plan.bundles().entrySet())) return;
        long next = Math.incrementExact(revision);
        assignments.putAll(plan.assignments());
        plan.assignments().forEach((slot, role) -> roleOwners.put(role, slot));
        bundles.putAll(plan.bundles());
        revision = next;
    }

    public ClaimBundle requireBundle(ClaimEntitlement entitlement) {
        var bundle = bundles.get(entitlement);
        if (bundle == null) throw new IllegalStateException("Missing claim bundle for " + entitlement);
        return bundle;
    }

    public void deliverPrimary(ClaimBundle bundle) {
        var entitlement = bundle.entitlement();
        if (entitlement.purpose() != ClaimPurpose.PRIMARY || !requireBundle(entitlement).equals(bundle))
            throw new IllegalArgumentException("Primary claim bundle was not committed");
        var knowledge = session.player(entitlement.recipient()).knowledge();
        if (!delivered.add(entitlement) || knowledge.entries().stream().anyMatch(entry ->
                entry.source().equals("instigator_safe_claims") && entry.value().roleIds().equals(bundle.roleIds()))) return;
        var entry = new net.methanium.veiled.game.knowledge.information.delivery.KnowledgeEntry(
            net.methanium.veiled.game.knowledge.information.delivery.ObservationType.ROLE_ABSENT,
            net.methanium.veiled.game.knowledge.information.value.InformationSubject.none(),
            net.methanium.veiled.game.knowledge.information.value.InformationValue.roles(bundle.roleIds()),
            "instigator_safe_claims", session.round(), session.phase());
        knowledge.add(entry);
        session.ledger().knowledgeGrant(session.factContext(), new net.methanium.veiled.game.history.information.KnowledgeGrantRecord(
            entitlement.recipient(), entry.source(), entry));
    }

    public RoleDefinition transformedAppearance(UUID owner, RoleDefinition replacement, int generation) {
        String issuance = replacement.id() + ":" + generation;
        var plan = prepareAcquisition(owner, issuance, replacement, replacement, true, false, false,
            session.random(RandomDomain.ABSENT_ROLE_ALLOCATION));
        commit(plan);
        return appearance(owner, issuance, plan.assignments());
    }

    public RoleDefinition startingAppearance(UUID owner) {
        return appearance(owner, STARTUP, assignments);
    }

    public RoleDefinition appearance(UUID owner, String issuance, Map<ReservationSlot, String> prepared) {
        var role = prepared.get(appearanceSlot(owner, issuance));
        if (role == null) throw new IllegalStateException("Missing reserved appearance for " + owner);
        return session.content().role(role);
    }

    private static ReservationSlot appearanceSlot(UUID owner, String issuance) {
        return new ReservationSlot(owner, ReservationPurpose.APPARENT_IDENTITY, issuance, 0);
    }

    private static ReservationSlot claimSlot(ClaimEntitlement entitlement, int index) {
        return new ReservationSlot(entitlement.recipient(), ReservationPurpose.PRIMARY_CLAIM, entitlement.issuance(), index);
    }
}
