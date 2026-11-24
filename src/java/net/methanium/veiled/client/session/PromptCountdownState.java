package net.methanium.veiled.client.session;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.methanium.veiled.network.view.gameplay.participant.ChoiceDeadlineView;
import net.methanium.veiled.network.view.gameplay.participant.ChoiceViewState;
import net.methanium.veiled.network.view.gameplay.participant.PendingPromptView;

public final class PromptCountdownState {
    private record Sample(ChoiceDeadlineView source, CountdownProjection clock) {}

    private UUID matchId;
    private UUID viewerId;
    private Map<UUID, Sample> samples = Map.of();

    public void accept(UUID match, UUID viewer, List<PendingPromptView> prompts, boolean paused, long clientTick) {
        if (!match.equals(matchId) || !viewer.equals(viewerId)) {
            clear();
            matchId = match;
            viewerId = viewer;
        }
        var next = new HashMap<UUID, Sample>();
        for (var prompt : prompts) {
            var progress = prompt.progress();
            if (!viewer.equals(prompt.ownerId()) || progress == null
                    || progress.state() != ChoiceViewState.AWAITING_INPUT || progress.inputDeadline() == null) continue;
            var incoming = progress.inputDeadline();
            var previous = samples.get(prompt.promptId());
            var source = previous != null && incoming.sampledTick() < previous.source().sampledTick()
                ? previous.source() : incoming;
            boolean stopped = paused || !source.running();
            if (previous == null || !source.equals(previous.source())) {
                next.put(prompt.promptId(), new Sample(source,
                    CountdownProjection.sample(source.remainingTicks(), clientTick, stopped)));
            } else if (stopped != previous.clock().paused()) {
                next.put(prompt.promptId(), new Sample(source,
                    CountdownProjection.sample(previous.clock().remaining(clientTick), clientTick, stopped)));
            } else {
                next.put(prompt.promptId(), previous);
            }
        }
        samples = Map.copyOf(next);
    }

    public long remaining(UUID promptId, long clientTick) {
        var sample = samples.get(promptId);
        return sample == null ? -1 : sample.clock().remaining(clientTick);
    }

    public void clear() {
        matchId = null;
        viewerId = null;
        samples = Map.of();
    }
}
