package net.methanium.veiled.client.screen.recap;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import net.methanium.veiled.client.recap.ClientMatchRecapStore;
import net.methanium.veiled.client.recap.ClientRecapPageSession.ReferenceState;
import net.methanium.veiled.network.recap.RecapArchiveRow;
import net.methanium.veiled.network.recap.RecapArchiveSection;
import net.methanium.veiled.presentation.recap.model.MatchRecap;
import net.methanium.veiled.presentation.recap.model.RecapPlayer;
import net.methanium.veiled.presentation.recap.model.RecapRole;

public final class RecapReferenceContext {
    private final Map<String, RecapRole> roles;
    private final Map<UUID, String> names;
    private final Map<String, String> settings;
    private final ClientMatchRecapStore.Entry entry;

    public RecapReferenceContext(MatchRecap recap) {
        this(recap, null);
    }

    RecapReferenceContext(MatchRecap recap, ClientMatchRecapStore.Entry entry) {
        roles = recap.roles().stream().collect(Collectors.toUnmodifiableMap(RecapRole::id, role -> role));
        names = recap.players().stream().collect(Collectors.toUnmodifiableMap(RecapPlayer::id, RecapPlayer::name));
        settings = recap.settings();
        this.entry = entry;
    }

    public Optional<RecapRole> role(String id) {
        var role = roles.get(id);
        if (role == null && state(new RecapLink.Role(id)) == ReferenceState.PRESENT
                && entry.reference(RecapArchiveSection.ROLES, id) instanceof RecapArchiveRow.Role resolved) {
            role = resolved.value();
        }
        return Optional.ofNullable(role);
    }

    public String playerName(UUID id) {
        String name = names.get(id);
        if (name != null) return name;
        String key = id.toString();
        if (entry == null) return "?";
        return switch (entry.loadReference(RecapArchiveSection.PLAYERS, key)) {
            case PRESENT -> entry.reference(RecapArchiveSection.PLAYERS, key) instanceof RecapArchiveRow.Player resolved
                ? resolved.value().name() : "?";
            case LOADING, NOT_REQUESTED -> "…";
            default -> "?";
        };
    }

    public String setting(String key) {
        String value = settings.get(key);
        if (value == null && entry != null && entry.loadReference(RecapArchiveSection.SETTINGS, key) == ReferenceState.PRESENT
                && entry.reference(RecapArchiveSection.SETTINGS, key) instanceof RecapArchiveRow.Setting resolved) {
            value = resolved.value();
        }
        return value;
    }

    String termName(RecapLink link) {
        var term = RecapTextRenderer.term(link);
        var row = entry == null ? null : entry.reference(RecapArchiveSection.GLOSSARY, term.id());
        return row instanceof RecapArchiveRow.Glossary captured ? captured.nameKey() : term.nameTranslationKey();
    }

    String termDescription(RecapLink link) {
        var term = RecapTextRenderer.term(link);
        var row = entry == null ? null : entry.reference(RecapArchiveSection.GLOSSARY, term.id());
        return row instanceof RecapArchiveRow.Glossary captured ? captured.descriptionKey() : term.descriptionTranslationKey();
    }

    public Map<String, String> capturedSettings() {
        return settings;
    }

    public ReferenceState state(RecapLink link) {
        if (link instanceof RecapLink.Role role) {
            if (roles.containsKey(role.roleId())) return ReferenceState.PRESENT;
            return entry == null ? ReferenceState.ABSENT : entry.loadReference(RecapArchiveSection.ROLES, role.roleId());
        }
        try {
            var term = RecapTextRenderer.term(link);
            return entry == null || !entry.paged() ? ReferenceState.PRESENT
                : entry.loadReference(RecapArchiveSection.GLOSSARY, term.id());
        } catch (IllegalArgumentException invalid) {
            return ReferenceState.ABSENT;
        }
    }

    public boolean permits(RecapLink link) {
        return state(link) != ReferenceState.ABSENT;
    }
}
