package net.methanium.veiled.client.screen;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.UUID;

import net.minecraft.resources.Identifier;
import net.methanium.veiled.game.information.InformationValueType;
import net.methanium.veiled.game.presentation.ActionPresentationRegistry;
import net.methanium.veiled.network.view.PlayerGameView;
import net.methanium.veiled.network.view.PublicActionKind;
import net.methanium.veiled.network.view.PublicActionView;
import net.methanium.veiled.network.view.AbilityView;
import net.methanium.veiled.game.MatchPhase;

enum DiagramBadge {
    KILL("kill"),
    MURDER_TARGET("murder_target"),
    PROTECT("protect"),
    PROTECTED("protected"),
    BODYGUARD_PROTECT("protect_bodyguard"),
    HOSTESS_PROTECT("hostes_protect"),
    TASTER_PROTECT("protect_taster"),
    INNKEEPER_PROTECT("protect_innkeeper"),
    PARDONER_PROTECT("protect_pardoner"),
    POISON("poison"),
    ADDER_POISON("adder_poison"),
    ADDER_KILL("adder_kill"),
    POISONED("poisoned"),
    CURSE("curse"),
    WITCH_CURSE("witch_curse"),
    VOTE_CURSE("vote_curse"),
    INVESTIGATE("investigate"),
    GUESS("guess"),
    BUTLER("butler"),
    MOONCHILD("moonchild"),
    KLUTZ("klutz"),
    REVIVE("revive"),
    PLAGUE("plague"),
    PLAGUE_TARGET("plague_target"),
    ADVOCATE("advocate"),
    AGITATOR("agitator"),
    FEARMONGER("fearmonger"),
    EXORCIST("exorcist"),
    NIGHTWATCHMAN("nightwatchman"),
    DEVOURED("devoured"),
    AUDITOR("auditor"),
    APOTHECARY("apothecary"),
    INFILTRATOR("infiltrator"),
    SENTINEL("sentinel"),
    CARTOGRAPHER("cartographer"),
    FORGER("forger"),
    CENSOR("censor"),
    BALLOT_THIEF("ballot_thief"),
    HEADSMAN("headsman"),
    MIMIC("mimic"),
    REAPER("reaper"),
    HARBINGER_MARK("harbinger_mark"),
    HARBINGER_KILL("harbinger_kill"),
    POTENTIAL_MAN("potential_man"),
    GENERIC("generic");

    private final String id;
    private final Identifier texture;

    DiagramBadge(String name) {
        id = name;
        texture = Identifier.fromNamespaceAndPath("veiled", "textures/gui/sprites/ui/badges/" + name + ".png");
    }

    Identifier texture() { return texture; }

    static boolean editable(PlayerGameView view, AbilityView action) {
        return view.phase() == MatchPhase.NIGHT_SELECTION && !action.selectionLocked() && action.availableNow();
    }

    static DiagramBadge fromId(String id) {
        for (var badge : values()) if (badge.id.equals(id)) return badge;
        return GENERIC;
    }

    static List<DiagramBadge> resolve(PlayerGameView view, DiagramPlayer player, DiagramInteractionSnapshot interaction,
            List<DiagramMarker> markers) {
        var badges = EnumSet.noneOf(DiagramBadge.class);
        badges.addAll(fromPublicActions(view.publicActions(), view.round(), player.player().id()));
        if (view.privatePlaguePlayers().contains(player.player().id())) badges.add(PLAGUE);
        if (view.privateHostessNeighbours().contains(player.player().id())) badges.add(HOSTESS_PROTECT);
        if (view.privateAdderKillPlayers().contains(player.player().id())) badges.add(ADDER_KILL);
        else if (view.privateAdderPoisonPlayers().contains(player.player().id())) badges.add(ADDER_POISON);
        var cartographerTargets = interaction.active() && "cartographer".equals(interaction.presentationId())
            ? interaction.orderedPlayers()
            : view.abilities().stream().filter(action -> action.id().equals("cartographer_info") && action.selectedTarget() != null)
                .map(action -> action.selectedTarget().players()).findFirst().orElse(List.of());
        if (cartographerTargets.size() == 2 && player.player().alive()) {
            var first = view.players().stream().filter(candidate -> candidate.id().equals(cartographerTargets.getFirst())).findFirst();
            var second = view.players().stream().filter(candidate -> candidate.id().equals(cartographerTargets.getLast())).findFirst();
            if (first.isPresent() && second.isPresent()) {
                int seats = view.tableLayout().seatCount();
                int distance = Math.floorMod(second.get().seatIndex() - first.get().seatIndex(), seats);
                int offset = Math.floorMod(player.player().seatIndex() - first.get().seatIndex(), seats);
                if (offset > 0 && offset < distance) badges.add(CARTOGRAPHER);
            }
        }
        for (var action : player.ownActions()) {
            if (editable(view, action)) continue;
            if (action.id().equals("cartographer_info")) continue;
            if (action.id().equals("adder_poison") && (!player.player().alive() || badges.contains(ADDER_KILL))) continue;
            badges.add(fromId(ActionPresentationRegistry.badgeIdForAbility(action.id())));
        }
        var latestGrimoire = view.knowledge().stream()
            .filter(knowledge -> knowledge.value().type() == InformationValueType.GRIMOIRE)
            .reduce((previous, current) -> current);
        latestGrimoire.ifPresent(knowledge -> {
            for (var entry : knowledge.value().grimoire()) {
                if (!entry.player().equals(player.player().id())) continue;
                for (var mark : entry.marks()) {
                    switch (mark.type()) {
                        case BADGE -> badges.add(fromId(mark.detailId()));
                        case PROTECTED -> badges.add(PROTECTED);
                        case MURDER_TARGET -> badges.add(MURDER_TARGET);
                        case STATUS -> {
                            switch (mark.detailId()) {
                                case "poisoned" -> badges.add(POISONED);
                                case "witch_curse" -> badges.add(WITCH_CURSE);
                                case "vote_curse" -> badges.add(VOTE_CURSE);
                                case "plague_infected" -> badges.add(PLAGUE);
                                default -> {}
                            }
                        }
                    }
                }
            }
        });
        markers.stream().filter(marker -> marker.source() == DiagramMarkerSource.ACTIVE_SELECTION
                || marker.source() == DiagramMarkerSource.HOVER_PREVIEW).findFirst()
            .filter(marker -> marker.abilityId() != null)
            .ifPresent(marker -> badges.remove(fromId(ActionPresentationRegistry.badgeIdForAbility(marker.abilityId()))));
        var effects = new EnumMap<DiagramBadge, DiagramBadge>(DiagramBadge.class);
        for (var badge : badges) {
            effects.merge(badge.effect(), badge,
                (previous, current) -> current == current.effect() ? previous : current);
        }
        return badges.stream().filter(badge -> effects.get(badge.effect()) == badge).toList();
    }

    private DiagramBadge effect() {
        return switch (this) {
            case POISON, ADDER_POISON -> POISONED;
            case PROTECT, BODYGUARD_PROTECT, HOSTESS_PROTECT, PARDONER_PROTECT -> PROTECTED;
            case KILL, ADDER_KILL, HEADSMAN, MIMIC, REAPER, HARBINGER_KILL -> MURDER_TARGET;
            case CURSE -> WITCH_CURSE;
            case PLAGUE_TARGET -> PLAGUE;
            default -> this;
        };
    }

    static List<DiagramBadge> fromPublicActions(List<PublicActionView> actions, int round, UUID player) {
        return actions.stream()
            .filter(action -> action.kind() == PublicActionKind.PLAYER_ACTION && action.round() == round
                && action.target().players().contains(player)
                && (ActionPresentationRegistry.MOONCHILD_CHOICE.equals(action.presentationId())
                    || !ActionPresentationRegistry.byId(action.presentationId()).publicSentenceKey().isBlank()))
            .map(action -> fromPresentationId(action.presentationId())).distinct().toList();
    }

    private static DiagramBadge fromPresentationId(String presentationId) {
        if (presentationId == null) return GENERIC;
        return switch (presentationId) {
            case ActionPresentationRegistry.KILL -> KILL;
            case ActionPresentationRegistry.PROTECT -> PROTECT;
            case ActionPresentationRegistry.POISON -> POISON;
            case ActionPresentationRegistry.CURSE -> CURSE;
            case ActionPresentationRegistry.INVESTIGATE -> INVESTIGATE;
            case ActionPresentationRegistry.GUESS -> GUESS;
            case ActionPresentationRegistry.PICK_MASTER -> BUTLER;
            case ActionPresentationRegistry.MOONCHILD_CHOICE -> MOONCHILD;
            case ActionPresentationRegistry.KLUTZ_CHOICE -> KLUTZ;
            default -> GENERIC;
        };
    }
}
