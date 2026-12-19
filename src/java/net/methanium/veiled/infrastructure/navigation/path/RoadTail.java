package net.methanium.veiled.infrastructure.navigation.path;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.methanium.veiled.map.navigation.DestinationKey;
import net.minecraft.core.BlockPos;

/**
 * The road part of a selected itinerary, from the first marker after the local attachment to the destination. It depends
 * on the destination and the blocked portals it was checked against, never on the player's pose, so a later attachment
 * from another position may continue along it from any of its markers. A tail captured from a validated prefix ends
 * before the destination and is only as validated as its recorded guarantee.
 */
public final class RoadTail {
    public enum Use { OFFERED, REUSED, UNMATCHED, INVALIDATED }

    private static final int PASSAGE_LIMIT = 4_096;

    private final DestinationKey destination;
    private final Set<BlockPos> blocked;
    private final List<PathPassage> passages;
    private final RouteGuarantee guarantee;
    private final boolean compiledMinimum;
    private final double[] remaining;

    private RoadTail(DestinationKey destination, Set<BlockPos> blocked, List<PathPassage> passages, RouteGuarantee guarantee,
            boolean compiledMinimum) {
        this.destination = destination;
        this.blocked = blocked;
        this.passages = passages;
        this.guarantee = guarantee;
        this.compiledMinimum = compiledMinimum;
        remaining = new double[passages.size()];
        double cost = 0;
        for (int i = passages.size() - 1; i >= 0; i--) remaining[i] = cost += passages.get(i).cost();
    }

    // Copies paged road passages after the attachment suffix, up to the retention limit.
    static RoadTail capture(DestinationKey destination, Set<BlockPos> blocked, JourneyPassages itinerary,
            RouteGuarantee guarantee) throws IOException {
        return capture(destination, blocked, itinerary, guarantee, false);
    }

    static RoadTail capture(DestinationKey destination, Set<BlockPos> blocked, JourneyPassages itinerary,
            RouteGuarantee guarantee, boolean compiledMinimum) throws IOException {
        long first = itinerary.size() > 0 && itinerary.get(0).firstPiece() > 0 ? 1 : 0;
        long count = itinerary.size() - first;
        if (count == 0 || count > PASSAGE_LIMIT) return null;
        var passages = new ArrayList<PathPassage>((int) count);
        for (long i = first; i < itinerary.size(); i++) {
            var passage = itinerary.get(i);
            if (!passage.paged() || passage.origin() == null || passage.firstPiece() != 0) return null;
            passages.add(passage);
        }
        if (passages.getLast().terminal() != (guarantee == RouteGuarantee.FULLY_VALIDATED)) return null;
        return new RoadTail(destination, Set.copyOf(blocked), List.copyOf(passages), guarantee, compiledMinimum);
    }

    boolean matches(DestinationKey destination, Set<BlockPos> blocked) {
        return this.destination.equals(destination) && this.blocked.equals(blocked);
    }

    public DestinationKey destination() { return destination; }
    public int passages() { return passages.size(); }
    public RouteGuarantee guarantee() { return guarantee; }
    int compiledOffset(UUID point) { return compiledMinimum ? from(point) : -1; }
    PathPassage passage(int index) { return passages.get(index); }

    // Picks the cheapest attachment whose exit lies on this tail; a continuation's suffix leads into the tail.
    ForwardRoadQuery.Candidate select(List<LocalConnectorSearch.Attachment> entries,
            List<ForwardRoadQuery.InteriorEntry> continuations) throws IOException {
        int best = -1;
        double cost = Double.POSITIVE_INFINITY;
        LocalConnectorSearch.Attachment entry = null;
        PathPassage suffix = null;
        for (var marker : entries) {
            int index = from(marker.point().id());
            if (index >= 0 && marker.cost() + remaining[index] < cost) {
                best = index;
                cost = marker.cost() + remaining[index];
                entry = marker;
                suffix = null;
            }
        }
        for (var continuation : continuations) {
            int index = from(continuation.exit());
            double connector = continuation.attachment() == null ? 0 : continuation.attachment().cost();
            double total = connector + continuation.suffix().cost() + (index < 0 ? 0 : remaining[index]);
            if (index >= 0 && total < cost) {
                best = index;
                cost = total;
                entry = continuation.attachment();
                suffix = continuation.suffix();
            }
        }
        if (best < 0) return null;

        var itinerary = new JourneyPassages(false);
        try {
            if (suffix != null) itinerary.append(suffix);
            for (int i = best; i < passages.size(); i++) itinerary.append(passages.get(i));
        } catch (IOException | RuntimeException failure) {
            itinerary.close();
            throw failure;
        }
        return new ForwardRoadQuery.Candidate(entry, itinerary, cost, passages.getLast().index());
    }

    private int from(UUID point) {
        for (int i = 0; i < passages.size(); i++) if (passages.get(i).origin().from().equals(point)) return i;
        return -1;
    }
}
