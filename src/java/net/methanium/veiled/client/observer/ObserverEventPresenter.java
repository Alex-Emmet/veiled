package net.methanium.veiled.client.observer;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.methanium.veiled.game.knowledge.presentation.ActionPresentationRegistry;
import net.methanium.veiled.network.view.gameplay.publicview.PublicActionView;
import net.methanium.veiled.network.view.gameplay.publicview.PublicMatchView;
import net.minecraft.network.chat.Component;

public final class ObserverEventPresenter {
    private List<PublicActionView> actions = List.of();
    private Map<UUID, String> names = Map.of();
    private String language;
    private long resources = -1;
    private List<Component> rendered = List.of();
    private List<net.methanium.veiled.network.view.observer.ObserverEvent> recentEvents = List.of();
    private Map<UUID, String> recentNames = Map.of();
    private String recentLanguage;
    private long recentResources = -1;
    private List<Component> recentRendered = List.of();

    public List<Component> render(PublicMatchView view, String language, long resources) {
        var currentNames = new LinkedHashMap<UUID, String>();
        view.players().forEach(player -> currentNames.put(player.id(), player.name()));
        if (actions.equals(view.publicActions()) && names.equals(currentNames)
                && java.util.Objects.equals(this.language, language) && this.resources == resources) return rendered;
        actions = List.copyOf(view.publicActions()); names = Map.copyOf(currentNames);
        this.language = language; this.resources = resources;
        var groups = new LinkedHashMap<Integer, List<PublicActionView>>();
        actions.stream().sorted(Comparator.comparingInt(PublicActionView::round).thenComparingLong(PublicActionView::tick))
            .forEach(action -> groups.computeIfAbsent(action.round(), ignored -> new ArrayList<>()).add(action));
        var result = new ArrayList<Component>();
        groups.forEach((round, group) -> {
            var lines = new ArrayList<Component>();
            for (var action : group) {
                String key = ActionPresentationRegistry.byId(action.presentationId()).publicSentenceKey();
                if (!key.isBlank()) for (UUID target : action.target().players())
                    lines.add(Component.translatable(key, names.getOrDefault(target, target.toString())));
            }
            if (!lines.isEmpty()) { result.add(Component.translatable("hud.veiled.observe.actions.round", round)); result.addAll(lines); }
        });
        rendered = List.copyOf(result);
        return rendered;
    }
    public List<Component> recent(PublicMatchView view, List<net.methanium.veiled.network.view.observer.ObserverEvent> events,
            String language, long resources) {
        if (events.isEmpty()) return List.of();
        var currentNames = new LinkedHashMap<UUID, String>();
        view.players().forEach(player -> currentNames.put(player.id(), player.name()));
        if (recentEvents.equals(events) && recentNames.equals(currentNames)
                && java.util.Objects.equals(recentLanguage, language) && recentResources == resources) return recentRendered;
        recentEvents = List.copyOf(events); recentNames = Map.copyOf(currentNames);
        recentLanguage = language; recentResources = resources;
        var result = new ArrayList<Component>();
        result.add(Component.translatable("hud.veiled.observe.events.title"));
        for (var event : events) {
            result.add(Component.translatable("hud.veiled.observe.events.context", event.round(),
                Component.translatable("hud.veiled.observe.events.phase." + event.phase().name().toLowerCase(java.util.Locale.ROOT))));
            switch (event.detail()) {
                case net.methanium.veiled.network.view.observer.ObserverEvent.LockedVote vote -> result.add(
                    Component.translatable("hud.veiled.observe.events.locked", vote.sequence(), name(view, vote.voter()),
                        voteState(vote.shown().name())));
                case net.methanium.veiled.network.view.observer.ObserverEvent.Checkpoint checkpoint -> {
                    result.add(Component.translatable("hud.veiled.observe.events.checkpoint", checkpoint.nominationId()));
                    for (var row : checkpoint.rows()) {
                        result.add(Component.translatable("hud.veiled.observe.events.row", name(view, row.voter()),
                            voteState(row.shown().name()), voteState(row.counted().name()),
                            Component.translatable("hud.veiled.observe.events.base." + row.baseCause().name().toLowerCase(java.util.Locale.ROOT))));
                        for (var change : row.changes()) result.add(Component.translatable("hud.veiled.observe.events.modifier", modifier(change)));
                    }
                }
                case net.methanium.veiled.network.view.observer.ObserverEvent.Outcome outcome -> result.add(
                    Component.translatable("hud.veiled.observe.events.outcome", name(view, outcome.nominee()), outcome.yesVotes(),
                        outcome.requiredVotes(), outcome.placementScore(),
                        Component.translatable("hud.veiled.observe.events.board." + outcome.board().name().toLowerCase(java.util.Locale.ROOT))));
                case net.methanium.veiled.network.view.observer.ObserverEvent.Interrupted interrupted -> result.add(
                    Component.translatable("hud.veiled.observe.events.interrupted", interrupted.nominationId()));
                case net.methanium.veiled.network.view.observer.ObserverEvent.ActionResolution action -> result.add(
                    Component.translatable("hud.veiled.observe.events.action", name(view, action.actor()), action.abilityId(),
                        Component.translatable("hud.veiled.observe.events.action_status." + (action.interruptedAfterEffects()
                            ? "interrupted_after_effects" : action.status().name().toLowerCase(java.util.Locale.ROOT)))));
            }
        }
        recentRendered = List.copyOf(result);
        return recentRendered;
    }

    private static Component modifier(String id) {
        return switch (id) {
            case "devoured", "master_unlocked", "master_without_base_yes", "first_yes_cancelled", "forced_yes" ->
                Component.translatable("hud.veiled.observe.events.modifier_reason." + id);
            default -> Component.translatable("hud.veiled.observe.events.modifier_other", id);
        };
    }

    private static Component voteState(String state) {
        return Component.translatable("hud.veiled.observe.events.vote." + state.toLowerCase(java.util.Locale.ROOT));
    }

    private static String name(PublicMatchView view, UUID id) {
        return view.players().stream().filter(player -> player.id().equals(id)).map(player -> player.name()).findFirst().orElse(id.toString());
    }

}
