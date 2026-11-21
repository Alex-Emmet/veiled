package net.methanium.veiled.client.screen.diagram;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.game.knowledge.information.value.*;

import net.methanium.veiled.game.session.state.*;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.UUID;

import net.minecraft.resources.Identifier;
import net.methanium.veiled.game.knowledge.information.grimoire.GrimoireEntry;
import net.methanium.veiled.game.knowledge.information.value.InformationValueType;
import net.methanium.veiled.game.knowledge.presentation.ActionPresentationRegistry;
import net.methanium.veiled.network.view.gameplay.PlayerGameView;
import net.methanium.veiled.network.view.gameplay.publicview.PublicActionKind;
import net.methanium.veiled.network.view.gameplay.publicview.PublicActionView;
import net.methanium.veiled.network.view.gameplay.participant.AbilityView;
import net.methanium.veiled.game.session.state.MatchPhase;

enum DiagramBadge {
    KILL("kill"),
    LUNATIC_KILL("lunatic_kill"),
    LUNATIC_INSTIGATOR("lunatic_instigator"),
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
    GENERIC("generic"),
    TRIBUNAL_KILL("tribunal_kill", KILL),
    MARIONETTIST_KILL("marionettist_kill", KILL),
    TYRANT_KILL("tyrant_kill", KILL),
    SUICIDE_BOMBER_DETONATE("suicide_bomber_detonate", KILL),
    SLAYER_SHOT("slayer_shot", KILL),
    GODFATHER_KILL("godfather_kill", KILL),
    ASSASSIN_KILL("assassin_kill", KILL),
    IMP_KILL("imp_kill", KILL),
    SHABALOTH_KILL("shabaloth_kill", KILL),
    PO_KILL("po_kill", KILL),
    GREATER_IMP_KILL("greater_imp_kill", KILL),
    FANG_GU_KILL("fang_gu_kill", KILL),
    HYDRA_CONSENSUS("hydra_consensus", KILL),
    HITMAN_KILL("hitman_kill", KILL),
    HUNTER_GUESS("hunter_guess", KILL),
    SCYTHE_ANCHOR("scythe_anchor", KILL),
    HOSTAGE_KILL("hostage_kill", KILL),
    SNAKE_CHARMER_CHOOSE("snake_charmer_choose", INVESTIGATE),
    REGISTRAR_INFO("registrar_info", INVESTIGATE),
    TRACKER_INFO("tracker_info", INVESTIGATE),
    COLLECTOR_COPY("collector_copy", INVESTIGATE),
    GRAVE_ROBBER_CHOOSE("grave_robber_choose", INVESTIGATE),
    FORTUNE_TELLER_INFO("fortune_teller_info", INVESTIGATE),
    DREAMER_INFO("dreamer_info", INVESTIGATE),
    RAVENKEEPER_INFO("ravenkeeper_info", INVESTIGATE),
    SEAMSTRESS_INFO("seamstress_info", INVESTIGATE),
    CHAMBERMAID_INFO("chambermaid_info", INVESTIGATE),
    LOOKOUT_INFO("lookout_info", INVESTIGATE),
    APPRENTICE_CHOOSE("apprentice_choose", BUTLER),
    HEIR_PATRON("heir_patron", BUTLER),
    MISDIRECTOR_REDIRECT("misdirector_redirect", CURSE),
    WITCH_CURSE_ACTION("witch_curse_action", CURSE),
    VOTE_CURSE_ACTION("vote_curse_action", CURSE),
    VIGILANT_GUARD("vigilant_guard", PROTECT),
    COUNCILLOR_VETO("councillor_veto", PROTECT),
    HEALER_PROTECT("healer_protect", PROTECT),
    MONK_PROTECT("monk_protect", PROTECT),
    POISONER_POISON("poisoner_poison", POISON),
    GAMBLER_GUESS("gambler_guess", GUESS),
    JUGGLER_GUESSES("juggler_guesses", GUESS),
    TURNCOAT_CHOOSE("turncoat_choose", GUESS),
    HERETIC_NAME_ROLE("heretic_name_role", GUESS);

    private final String id;
    private final Identifier texture;
    private final DiagramBadge sharedEffect;

    DiagramBadge(String name) {
        this(name, null);
    }

    DiagramBadge(String name, DiagramBadge sharedEffect) {
        id = name;
        texture = Identifier.fromNamespaceAndPath("veiled", "textures/gui/sprites/ui/badges/" + name + ".png");
        this.sharedEffect = sharedEffect;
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
        if (!LunaticDiagramProjection.choicesForTarget(view, player.player().id()).isEmpty()) badges.add(LUNATIC_KILL);
        if (!LunaticDiagramProjection.instigatorBeliefsForTarget(view, player.player().id()).isEmpty()) badges.add(LUNATIC_INSTIGATOR);
        badges.addAll(publicBadges(view.publicActionMarkers(), player.player().id()));
        if (view.roleState().plaguePlayers().contains(player.player().id())) badges.add(PLAGUE);
        if (view.roleState().hostessNeighbours().contains(player.player().id())) badges.add(HOSTESS_PROTECT);
        if (view.roleState().adderKillPlayers().contains(player.player().id())) badges.add(ADDER_KILL);
        else if (view.roleState().adderPoisonPlayers().contains(player.player().id())) badges.add(ADDER_POISON);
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
        var history = net.methanium.veiled.client.history.ClientMatchHistory.status(view.matchId());
        var latestGrimoire = (history == net.methanium.veiled.client.history.ClientMatchHistory.Status.CURRENT
                ? view.knowledge().stream() : java.util.stream.Stream.<net.methanium.veiled.network.view.gameplay.participant.KnowledgeView>empty())
            .filter(knowledge -> knowledge.value().type() == InformationValueType.GRIMOIRE)
            .reduce((previous, current) -> current);
        latestGrimoire.ifPresent(knowledge -> knowledge.value().grimoire().stream()
            .filter(entry -> entry.player().equals(player.player().id())).forEach(entry -> addGrimoireBadges(badges, entry)));
        markers.stream().filter(marker -> marker.source() == DiagramMarkerSource.ACTIVE_SELECTION
                || marker.source() == DiagramMarkerSource.HOVER_PREVIEW).findFirst()
            .filter(marker -> marker.abilityId() != null)
            .ifPresent(marker -> badges.remove(fromId(ActionPresentationRegistry.badgeIdForAbility(marker.abilityId()))));
        return distinctEffects(badges);
    }

    static List<DiagramBadge> observerBadges(List<DiagramBadge> publicBadges, GrimoireEntry entry) {
        if (entry == null) return publicBadges;
        var badges = EnumSet.noneOf(DiagramBadge.class);
        badges.addAll(publicBadges);
        addGrimoireBadges(badges, entry);
        return distinctEffects(badges);
    }

    private static void addGrimoireBadges(EnumSet<DiagramBadge> badges, GrimoireEntry entry) {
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

    private static List<DiagramBadge> distinctEffects(EnumSet<DiagramBadge> badges) {
        var effects = new EnumMap<DiagramBadge, DiagramBadge>(DiagramBadge.class);
        for (var badge : badges) {
            effects.merge(badge.effect(), badge,
                (previous, current) -> current == current.effect() ? previous : current);
        }
        return badges.stream().filter(badge -> effects.get(badge.effect()) == badge).toList();
    }

    private DiagramBadge effect() {
        if (sharedEffect != null) return sharedEffect.effect();
        return switch (this) {
            case POISON, ADDER_POISON -> POISONED;
            case PROTECT, BODYGUARD_PROTECT, HOSTESS_PROTECT, PARDONER_PROTECT -> PROTECTED;
            case KILL, ADDER_KILL, HEADSMAN, MIMIC, REAPER, HARBINGER_KILL -> MURDER_TARGET;
            case CURSE -> WITCH_CURSE;
            case PLAGUE_TARGET -> PLAGUE;
            default -> this;
        };
    }

    static List<DiagramBadge> publicBadges(List<net.methanium.veiled.game.history.action.PublicActionMarker> markers, UUID player) {
        return markers.stream().filter(marker -> marker.players().contains(player))
            .map(marker -> fromPresentationId(marker.presentationId())).distinct().toList();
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
        return switch (DiagramMarkerType.fromPresentationId(presentationId)) {
            case KILL -> KILL;
            case PROTECT -> PROTECT;
            case POISON -> POISON;
            case CURSE -> CURSE;
            case INVESTIGATE -> INVESTIGATE;
            case GUESS -> GUESS;
            case PICK_MASTER -> BUTLER;
            case MOONCHILD_CHOICE -> MOONCHILD;
            case KLUTZ_CHOICE -> KLUTZ;
            default -> GENERIC;
        };
    }
}
