package net.methanium.veiled.client.observer;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import net.methanium.veiled.game.mechanics.meeting.MeetingDisplaySnapshot;
import net.methanium.veiled.network.view.gameplay.publicview.PublicMatchView;
import net.minecraft.network.chat.Component;

public final class ObserverMeetingPresenter {
    private ObserverMeetingPresenter() {}

    public static List<Component> lines(PublicMatchView view, MeetingDisplaySnapshot meeting, long turnSeconds) {
        var result = new ArrayList<Component>();
        result.add(Component.translatable("hud.veiled.observe.ballot.nominee", name(view, meeting.nominee())));
        if (meeting.settling()) result.add(Component.translatable("hud.veiled.observe.ballot.settling"));
        else if (meeting.currentVoter() != null) {
            result.add(Component.translatable("hud.veiled.observe.ballot.current_voter", name(view, meeting.currentVoter())));
            if (turnSeconds >= 0) result.add(Component.translatable("hud.veiled.observe.ballot.timer", turnSeconds));
        }
        result.add(Component.translatable("hud.veiled.observe.ballot.order",
            String.join(", ", meeting.order().stream().map(id -> name(view, id)).toList())));
        for (var vote : meeting.lockedVotes()) result.add(Component.translatable("hud.veiled.observe.ballot.locked_vote",
            name(view, vote.voter()), Component.translatable("hud.veiled.observe.ballot." + vote.intent().name().toLowerCase(Locale.ROOT))));
        return List.copyOf(result);
    }

    private static String name(PublicMatchView view, UUID id) {
        return view.players().stream().filter(player -> player.id().equals(id)).map(player -> player.name())
            .findFirst().orElse(id.toString());
    }
}
