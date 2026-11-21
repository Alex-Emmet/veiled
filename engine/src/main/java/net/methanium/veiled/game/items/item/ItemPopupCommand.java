package net.methanium.veiled.game.items.item;

import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import net.methanium.veiled.game.items.document.DocumentRecord;
import net.methanium.veiled.game.items.item.model.ItemLocation;
import net.methanium.veiled.game.session.state.MatchPhase;

/** Canonical client intent for an item popup mutation; also its replay identity. */
public sealed interface ItemPopupCommand {
    UUID sourceItem();

    record SealDocument(UUID sourceItem, DocumentRecord.Kind kind, UUID recipient) implements ItemPopupCommand {
        public SealDocument {
            Objects.requireNonNull(sourceItem);
            Objects.requireNonNull(kind);
        }
    }

    record SendLetter(UUID sourceItem, UUID recipient) implements ItemPopupCommand {
        public SendLetter {
            Objects.requireNonNull(sourceItem);
        }
    }

    record SignContract(UUID sourceItem) implements ItemPopupCommand {
        public SignContract {
            Objects.requireNonNull(sourceItem);
        }
    }

    record RegisterWill(UUID sourceItem) implements ItemPopupCommand {
        public RegisterWill {
            Objects.requireNonNull(sourceItem);
        }
    }

    record Inspect(UUID sourceItem, UUID targetItem, long expectedTargetRevision) implements ItemPopupCommand {
        public Inspect {
            Objects.requireNonNull(sourceItem);
            Objects.requireNonNull(targetItem);
        }
    }

    /** Server-owned match state read just before a fresh invocation; never part of the replay identity. */
    record Context(MatchPhase phase, int round, long tick, Set<UUID> livingParticipants, UUID seal,
            TargetAuthorization target) {
        public Context {
            Objects.requireNonNull(phase);
            livingParticipants = Set.copyOf(livingParticipants);
        }
    }

    /** Created by a server adapter after physical validation of the target; never decoded from client input. */
    record TargetAuthorization(UUID actor, UUID match, UUID item, long revision, ItemLocation location, Route route) {
        public enum Route { INVENTORY, GROUND }

        public TargetAuthorization {
            Objects.requireNonNull(actor);
            Objects.requireNonNull(match);
            Objects.requireNonNull(item);
            Objects.requireNonNull(location);
            Objects.requireNonNull(route);
        }
    }
}
