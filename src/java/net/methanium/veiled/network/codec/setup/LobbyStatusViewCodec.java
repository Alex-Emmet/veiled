package net.methanium.veiled.network.codec.setup;

import io.netty.handler.codec.DecoderException;
import java.util.EnumSet;
import java.util.Optional;
import net.methanium.veiled.network.payload.setup.room.LobbyActionResultPayload.Status;
import net.methanium.veiled.network.view.setup.room.LobbyActionToken;
import net.methanium.veiled.network.view.setup.room.LobbyAdminAction;
import net.methanium.veiled.network.view.setup.room.LobbyAdminView;
import net.methanium.veiled.network.view.setup.room.LobbyAdminView.Finalization;
import net.methanium.veiled.network.view.setup.room.LobbyAdminView.PreparationStep;
import net.methanium.veiled.network.view.setup.room.LobbyAdminView.Stability;
import net.methanium.veiled.network.view.setup.room.LobbyDiagnosticView;
import net.methanium.veiled.network.view.setup.room.LobbyDiagnosticView.Reason;
import net.methanium.veiled.network.view.setup.room.LobbyStatusView;
import net.methanium.veiled.network.view.setup.room.LobbyStatusView.Destination;
import net.methanium.veiled.network.view.setup.room.LobbyStatusView.Lifecycle;
import net.methanium.veiled.network.view.setup.room.LobbyStatusView.TutorialAdmission;
import net.minecraft.network.RegistryFriendlyByteBuf;

public final class LobbyStatusViewCodec {
    private LobbyStatusViewCodec() {}

    public static void write(RegistryFriendlyByteBuf buf, LobbyStatusView status) {
        destination(buf, status.destination());
        lifecycle(buf, status.lifecycle());
        buf.writeVarLong(status.preparationGeneration());
        tutorialAdmission(buf, status.tutorialAdmission());
        buf.writeNullable(status.administration().orElse(null), (ignored, admin) -> writeAdmin(buf, admin));
    }

    public static LobbyStatusView read(RegistryFriendlyByteBuf buf) {
        return new LobbyStatusView(destination(buf), lifecycle(buf), buf.readVarLong(), tutorialAdmission(buf),
            Optional.ofNullable(buf.readNullable(ignored -> readAdmin(buf))));
    }

    private static void writeAdmin(RegistryFriendlyByteBuf buf, LobbyAdminView admin) {
        var restart = admin.nextRestart();
        buf.writeBoolean(restart.enabled());
        writeRelease(buf, restart.target());
        buf.writeVarLong(restart.stabilityMillis());
        buf.writeByte(switch (restart.availability()) {
            case AVAILABLE -> 0;
            case OFFLINE_DECOMMISSION_REQUIRED -> 1;
            case BUSY -> 2;
            case RECONCILIATION_REQUIRED -> 3;
            case UNREAD -> 4;
        });
        buf.writeNullable(restart.unresolvedOperation().orElse(null), (buffer, id) -> buffer.writeUUID(id));
        buf.writeVarLong(restart.revision());
        buf.writeVarLong(admin.inventoryGeneration());
        writeRelease(buf, admin.installedRelease());
        writeRelease(buf, admin.readyRelease());
        writeRelease(buf, admin.stableRelease());
        stability(buf, admin.stability());
        buf.writeBoolean(admin.cleanupPending());
        preparationStep(buf, admin.preparationStep());
        finalization(buf, admin.finalization());
        writeDiagnostic(buf, admin.operationalFailure());
        writeDiagnostic(buf, admin.finalizationFailure());
        buf.writeNullable(admin.actionToken().orElse(null), (ignored, token) -> writeToken(buf, token));
        buf.writeByte(admin.actions().size());
        for (var action : LobbyAdminAction.values()) if (admin.actions().contains(action)) action(buf, action);
    }

    private static LobbyAdminView readAdmin(RegistryFriendlyByteBuf buf) {
        boolean enabled = buf.readBoolean();
        var selected = readRelease(buf);
        long millis = buf.readVarLong();
        var availability = switch (buf.readUnsignedByte()) {
            case 0 -> LobbyAdminView.SelectionAvailability.AVAILABLE;
            case 1 -> LobbyAdminView.SelectionAvailability.OFFLINE_DECOMMISSION_REQUIRED;
            case 2 -> LobbyAdminView.SelectionAvailability.BUSY;
            case 3 -> LobbyAdminView.SelectionAvailability.RECONCILIATION_REQUIRED;
            case 4 -> LobbyAdminView.SelectionAvailability.UNREAD;
            default -> throw new DecoderException("Unknown lobby selection availability");
        };
        var restart = new LobbyAdminView.NextRestart(enabled, selected, millis, availability,
            Optional.ofNullable(buf.readNullable(buffer -> buffer.readUUID())), buf.readVarLong());
        long inventoryGeneration = buf.readVarLong();
        var installed = readRelease(buf);
        var ready = readRelease(buf);
        var stable = readRelease(buf);
        var stability = stability(buf);
        boolean cleanupPending = buf.readBoolean();
        var step = preparationStep(buf);
        var finalization = finalization(buf);
        var operationalFailure = readDiagnostic(buf);
        var finalizationFailure = readDiagnostic(buf);
        var token = Optional.ofNullable(buf.readNullable(ignored -> readToken(buf)));
        int count = buf.readUnsignedByte();
        if (count > LobbyAdminAction.values().length) throw new DecoderException("Too many lobby actions");
        var actions = EnumSet.noneOf(LobbyAdminAction.class);
        for (int i = 0; i < count; i++) {
            if (!actions.add(action(buf))) throw new DecoderException("Duplicate lobby action");
        }
        return new LobbyAdminView(restart, inventoryGeneration, installed, ready, stable, stability, cleanupPending,
            step, finalization, operationalFailure, finalizationFailure, token, actions);
    }

    private static void writeRelease(RegistryFriendlyByteBuf buf, Optional<String> release) {
        buf.writeNullable(release.orElse(null), (buffer, id) -> buffer.writeUtf(id, LobbyAdminView.MAX_RELEASE_ID));
    }

    private static Optional<String> readRelease(RegistryFriendlyByteBuf buf) {
        return Optional.ofNullable(buf.readNullable(buffer -> buffer.readUtf(LobbyAdminView.MAX_RELEASE_ID)));
    }

    private static void writeDiagnostic(RegistryFriendlyByteBuf buf, Optional<LobbyDiagnosticView> diagnostic) {
        buf.writeNullable(diagnostic.orElse(null), (buffer, value) -> {
            reason(buf, value.reason());
            buffer.writeNullable(value.incidentId().orElse(null), (out, id) -> out.writeUUID(id));
        });
    }

    private static Optional<LobbyDiagnosticView> readDiagnostic(RegistryFriendlyByteBuf buf) {
        return Optional.ofNullable(buf.readNullable(buffer -> new LobbyDiagnosticView(reason(buf),
            Optional.ofNullable(buffer.readNullable(value -> value.readUUID())))));
    }

    public static void writeToken(RegistryFriendlyByteBuf buf, LobbyActionToken token) {
        buf.writeUUID(token.roomEpoch());
        buf.writeUUID(token.installationId());
        buf.writeVarLong(token.preparationGeneration());
        buf.writeVarLong(token.actionRevision());
    }

    public static LobbyActionToken readToken(RegistryFriendlyByteBuf buf) {
        return new LobbyActionToken(buf.readUUID(), buf.readUUID(), buf.readVarLong(), buf.readVarLong());
    }

    private static void destination(RegistryFriendlyByteBuf buf, Destination value) {
        buf.writeByte(switch (value) {
            case FALLBACK -> 0;
            case PUBLIC_LOBBY -> 1;
            case RECOVERY -> 2;
            case UNAVAILABLE -> 3;
        });
    }

    private static Destination destination(RegistryFriendlyByteBuf buf) {
        return switch (buf.readUnsignedByte()) {
            case 0 -> Destination.FALLBACK;
            case 1 -> Destination.PUBLIC_LOBBY;
            case 2 -> Destination.RECOVERY;
            case 3 -> Destination.UNAVAILABLE;
            default -> throw new DecoderException("Unknown lobby destination tag");
        };
    }

    private static void lifecycle(RegistryFriendlyByteBuf buf, Lifecycle value) {
        buf.writeByte(switch (value) {
            case DISABLED -> 0;
            case PREPARING -> 1;
            case READY -> 2;
            case CLEANING -> 3;
            case RETRY_WAIT -> 4;
            case RECOVERY_REQUIRED -> 5;
            case STOPPING -> 6;
            case STOPPED -> 7;
        });
    }

    private static Lifecycle lifecycle(RegistryFriendlyByteBuf buf) {
        return switch (buf.readUnsignedByte()) {
            case 0 -> Lifecycle.DISABLED;
            case 1 -> Lifecycle.PREPARING;
            case 2 -> Lifecycle.READY;
            case 3 -> Lifecycle.CLEANING;
            case 4 -> Lifecycle.RETRY_WAIT;
            case 5 -> Lifecycle.RECOVERY_REQUIRED;
            case 6 -> Lifecycle.STOPPING;
            case 7 -> Lifecycle.STOPPED;
            default -> throw new DecoderException("Unknown lobby lifecycle tag");
        };
    }

    private static void tutorialAdmission(RegistryFriendlyByteBuf buf, TutorialAdmission value) {
        buf.writeByte(switch (value) {
            case NOT_REQUIRED -> 0;
            case READY -> 1;
            case INCOMPLETE -> 2;
            case LOADING -> 3;
            case WRITING -> 4;
            case STORAGE_UNAVAILABLE -> 5;
            case INVALID_CHECKPOINT -> 6;
            case UNSUPPORTED -> 7;
        });
    }

    private static TutorialAdmission tutorialAdmission(RegistryFriendlyByteBuf buf) {
        return switch (buf.readUnsignedByte()) {
            case 0 -> TutorialAdmission.NOT_REQUIRED;
            case 1 -> TutorialAdmission.READY;
            case 2 -> TutorialAdmission.INCOMPLETE;
            case 3 -> TutorialAdmission.LOADING;
            case 4 -> TutorialAdmission.WRITING;
            case 5 -> TutorialAdmission.STORAGE_UNAVAILABLE;
            case 6 -> TutorialAdmission.INVALID_CHECKPOINT;
            case 7 -> TutorialAdmission.UNSUPPORTED;
            default -> throw new DecoderException("Unknown lobby tutorialAdmission tag");
        };
    }

    private static void preparationStep(RegistryFriendlyByteBuf buf, PreparationStep value) {
        buf.writeByte(switch (value) {
            case NONE -> 0;
            case VERIFYING_ARTIFACTS -> 1;
            case LOADING_CHUNKS -> 2;
            case ATTACHING_SCENE -> 3;
            case VALIDATING_WORLD -> 4;
        });
    }

    private static PreparationStep preparationStep(RegistryFriendlyByteBuf buf) {
        return switch (buf.readUnsignedByte()) {
            case 0 -> PreparationStep.NONE;
            case 1 -> PreparationStep.VERIFYING_ARTIFACTS;
            case 2 -> PreparationStep.LOADING_CHUNKS;
            case 3 -> PreparationStep.ATTACHING_SCENE;
            case 4 -> PreparationStep.VALIDATING_WORLD;
            default -> throw new DecoderException("Unknown lobby preparationStep tag");
        };
    }

    private static void stability(RegistryFriendlyByteBuf buf, Stability value) {
        buf.writeByte(switch (value) {
            case NOT_OBSERVED -> 0;
            case OBSERVING -> 1;
            case CHECKPOINTED -> 2;
        });
    }

    private static Stability stability(RegistryFriendlyByteBuf buf) {
        return switch (buf.readUnsignedByte()) {
            case 0 -> Stability.NOT_OBSERVED;
            case 1 -> Stability.OBSERVING;
            case 2 -> Stability.CHECKPOINTED;
            default -> throw new DecoderException("Unknown lobby stability tag");
        };
    }

    private static void finalization(RegistryFriendlyByteBuf buf, Finalization value) {
        buf.writeByte(switch (value) {
            case NOT_REQUIRED -> 0;
            case PENDING -> 1;
            case RUNNING -> 2;
            case RETRY_WAIT -> 3;
            case COMPLETE -> 4;
            case ATTENTION_REQUIRED -> 5;
        });
    }

    private static Finalization finalization(RegistryFriendlyByteBuf buf) {
        return switch (buf.readUnsignedByte()) {
            case 0 -> Finalization.NOT_REQUIRED;
            case 1 -> Finalization.PENDING;
            case 2 -> Finalization.RUNNING;
            case 3 -> Finalization.RETRY_WAIT;
            case 4 -> Finalization.COMPLETE;
            case 5 -> Finalization.ATTENTION_REQUIRED;
            default -> throw new DecoderException("Unknown lobby finalization tag");
        };
    }

    private static void reason(RegistryFriendlyByteBuf buf, Reason value) {
        buf.writeByte(switch (value) {
            case ARTIFACT_VERIFICATION -> 0;
            case PREPARATION -> 1;
            case CLEANUP -> 2;
            case FINALIZATION -> 3;
            case CAPACITY_BUSY -> 4;
            case CAPACITY_LIMIT -> 5;
        });
    }

    private static Reason reason(RegistryFriendlyByteBuf buf) {
        return switch (buf.readUnsignedByte()) {
            case 0 -> Reason.ARTIFACT_VERIFICATION;
            case 1 -> Reason.PREPARATION;
            case 2 -> Reason.CLEANUP;
            case 3 -> Reason.FINALIZATION;
            case 4 -> Reason.CAPACITY_BUSY;
            case 5 -> Reason.CAPACITY_LIMIT;
            default -> throw new DecoderException("Unknown lobby reason tag");
        };
    }

    public static void action(RegistryFriendlyByteBuf buf, LobbyAdminAction value) {
        buf.writeByte(switch (value) {
            case RETRY_PREPARATION -> 0;
            case RECONCILE_FINALIZATION -> 1;
            case RECHECK_PREPARATION -> 2;
        });
    }

    public static LobbyAdminAction action(RegistryFriendlyByteBuf buf) {
        return switch (buf.readUnsignedByte()) {
            case 0 -> LobbyAdminAction.RETRY_PREPARATION;
            case 1 -> LobbyAdminAction.RECONCILE_FINALIZATION;
            case 2 -> LobbyAdminAction.RECHECK_PREPARATION;
            default -> throw new DecoderException("Unknown lobby action tag");
        };
    }

    public static void result(RegistryFriendlyByteBuf buf, Status value) {
        buf.writeByte(switch (value) {
            case ACCEPTED -> 0;
            case STALE_CONTEXT -> 1;
            case UNAVAILABLE -> 2;
            case FORBIDDEN -> 3;
            case BUSY -> 4;
        });
    }

    public static Status result(RegistryFriendlyByteBuf buf) {
        return switch (buf.readUnsignedByte()) {
            case 0 -> Status.ACCEPTED;
            case 1 -> Status.STALE_CONTEXT;
            case 2 -> Status.UNAVAILABLE;
            case 3 -> Status.FORBIDDEN;
            case 4 -> Status.BUSY;
            default -> throw new DecoderException("Unknown lobby result tag");
        };
    }
}
