package net.methanium.veiled.client.screen;

import java.util.*;
import net.methanium.veiled.client.ClientBookReferenceState;
import net.methanium.veiled.client.ClientRoomState;
import net.methanium.veiled.network.payload.documents.BookReferencePayload;
import net.methanium.veiled.network.view.*;

final class ReferenceProtocolFixture {
    private ReferenceProtocolFixture() {}

    static void receive(UUID scope, BookReferenceView book, PublicMatchSettingsView settings, UUID result) {
        var connected = Objects.requireNonNull(ClientRoomState.view());
        UUID epoch = connected.roomEpoch();
        UUID match = scope.equals(BookReferencePayload.WAITING) ? null : scope;
        ClientRoomState.update(new RoomView(epoch, connected.roomRevision() + 1, connected.mode(),
            match == null ? RoomStage.WAITING : RoomStage.MATCH_ACTIVE,
            match == null ? PlayerSurface.PUBLIC_LOBBY : PlayerSurface.ACTIVE_PARTICIPANT,
            connected.capabilities(), connected.configRevision(), connected.editorContextRevision(), connected.rosterRevision(), connected.publicRulesRevision(),
            connected.players(), connected.startStatus(), match, result,connected.waitingCycle(),connected.selectionRevision()));
        net.methanium.veiled.client.ClientRoomSession.accept(ClientRoomState.view());
        var previous = ClientBookReferenceState.documentForMatch(scope);
        long revision = previous == null ? 0 : previous.revision() + 1;
        ClientBookReferenceState.update(new BookReferencePayload(new PublicReferenceDocument(new ReferenceKey(epoch, scope),
            revision, new PublicReferenceContent(book, settings, List.of()))));
        ClientLetterInbox.referencesChanged();
    }
}
