package net.methanium.veiled.client.recap;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.methanium.veiled.presentation.recap.model.MatchRecap;

public final class RecapHistoryIndex {
    private final Map<Long, Integer> rows = new HashMap<>();
    private final Map<Long, Integer> evidence = new HashMap<>();
    private final List<Integer> detailRows = new ArrayList<>();

    RecapHistoryIndex(MatchRecap recap) {
        for (var subtitle : recap.story().subtitles()) {
            for (long fact : subtitle.supportingFactIds()) evidence.put(fact, -1);
        }
        var history = recap.rows();
        for (int i = 0; i < history.size(); i++) {
            var row = history.get(i);
            rows.put(row.rowId(), i);
            for (long fact : row.supportingFactIds()) evidence.replace(fact, -1, i);
            if (!row.details().isEmpty() || row.ballot().isPresent()) detailRows.add(i);
        }
    }

    public int row(long id) {
        return rows.getOrDefault(id, -1);
    }

    public int firstEvidenceRow(List<Long> ids) {
        int first = Integer.MAX_VALUE;
        for (long fact : ids) {
            int row = evidence.getOrDefault(fact, -1);
            if (row >= 0) first = Math.min(first, row);
        }
        return first == Integer.MAX_VALUE ? -1 : first;
    }

    public int nextDetailRow(Long id) {
        int previous = id == null ? -1 : java.util.Collections.binarySearch(detailRows, row(id));
        int index = previous < 0 ? -previous - 1 : previous + 1;
        return index >= detailRows.size() ? -1 : detailRows.get(index);
    }
}
