package net.methanium.veiled.client.screen.book.workspace;

import net.methanium.veiled.client.session.*;
import net.methanium.veiled.client.setup.*;

import net.methanium.veiled.client.screen.*;

import java.util.*;
import net.methanium.veiled.client.setup.ClientBookReferenceState;
import net.methanium.veiled.client.setup.ClientRoomState;
import net.methanium.veiled.network.payload.documents.BookReferencePayload;
import net.methanium.veiled.network.view.gameplay.*;
import net.methanium.veiled.network.view.gameplay.publicview.*;
import net.methanium.veiled.network.view.gameplay.participant.*;
import net.methanium.veiled.network.view.setup.settings.*;
import net.methanium.veiled.network.view.setup.roster.*;
import net.methanium.veiled.network.view.setup.room.*;
import net.methanium.veiled.network.view.cartography.*;
import net.methanium.veiled.network.view.reference.*;
import net.methanium.veiled.network.view.recap.*;

public final class ReferenceProtocolFixture {
    private ReferenceProtocolFixture() {}

    public static void receive(UUID scope, BookReferenceView book, PublicMatchSettingsView settings, UUID result) {
        var connected = Objects.requireNonNull(ClientRoomState.view());
        UUID epoch = connected.roomEpoch();
        UUID match = scope.equals(BookReferencePayload.WAITING) ? null : scope;
        ClientRoomState.update(new RoomView(epoch, connected.roomRevision() + 1, connected.mode(),
            match == null ? RoomStage.WAITING : RoomStage.MATCH_ACTIVE,
            match == null ? PlayerSurface.PUBLIC_LOBBY : PlayerSurface.ACTIVE_PARTICIPANT,
            connected.capabilities(), connected.configRevision(), connected.editorContextRevision(), connected.rosterRevision(), connected.publicRulesRevision(),
            connected.players(), connected.startStatus(), match, result,connected.waitingCycle(),connected.selectionRevision()));
        net.methanium.veiled.client.session.ClientRoomSession.accept(ClientRoomState.view());
        var previous = ClientBookReferenceState.documentForMatch(scope);
        long revision = previous == null ? 0 : previous.revision() + 1;
        ClientBookReferenceState.update(new BookReferencePayload(new PublicReferenceDocument(new ReferenceKey(epoch, scope),
            revision, new PublicReferenceContent(book, settings, List.of()))));
        ClientLetterInbox.referencesChanged();
    }
}
