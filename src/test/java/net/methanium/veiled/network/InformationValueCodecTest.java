package net.methanium.veiled.network;

import net.methanium.veiled.game.knowledge.information.delivery.*;
import net.methanium.veiled.game.knowledge.information.grimoire.*;
import net.methanium.veiled.game.knowledge.information.value.*;

import net.methanium.veiled.network.codec.cartography.*;
import net.methanium.veiled.network.codec.common.*;
import net.methanium.veiled.network.codec.gameplay.*;
import net.methanium.veiled.network.codec.reference.*;
import net.methanium.veiled.network.codec.setup.*;
import net.methanium.veiled.network.payload.gameplay.action.*;
import net.methanium.veiled.network.payload.gameplay.feedback.*;
import net.methanium.veiled.network.payload.gameplay.meeting.*;
import net.methanium.veiled.network.payload.gameplay.shop.*;
import net.methanium.veiled.network.payload.gameplay.spatial.*;
import net.methanium.veiled.network.payload.setup.map.*;
import net.methanium.veiled.network.payload.setup.room.*;
import net.methanium.veiled.network.payload.setup.roster.*;
import net.methanium.veiled.network.payload.setup.settings.*;
import net.methanium.veiled.network.payload.setup.snapshot.*;
import net.methanium.veiled.network.projection.gameplay.*;
import net.methanium.veiled.network.projection.reference.*;
import net.methanium.veiled.network.receiver.documents.*;
import net.methanium.veiled.network.receiver.gameplay.*;
import net.methanium.veiled.network.receiver.inventory.*;
import net.methanium.veiled.network.receiver.mapeditor.*;
import net.methanium.veiled.network.receiver.photography.*;
import net.methanium.veiled.network.receiver.setup.*;
import net.methanium.veiled.network.receiver.spatial.*;


import net.methanium.veiled.network.codec.gameplay.InformationValueCodec;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.netty.buffer.Unpooled;
import net.methanium.veiled.game.knowledge.information.grimoire.GrimoireEntry;
import net.methanium.veiled.game.knowledge.information.grimoire.GrimoireMark;
import net.methanium.veiled.game.knowledge.information.grimoire.GrimoireMarkType;
import net.methanium.veiled.game.knowledge.information.value.InformationValue;
import net.methanium.veiled.game.knowledge.information.value.PlayerRoleValue;
import net.methanium.veiled.game.knowledge.information.value.InformationSubject;
import net.methanium.veiled.game.knowledge.information.delivery.ObservationType;
import net.methanium.veiled.game.knowledge.information.delivery.ReceivedInformationValue;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;

class InformationValueCodecTest {
    @Test
    void playerRolePairsRoundTrip() {
        InformationValue original = InformationValue.playerRoles(List.of(
            new PlayerRoleValue(UUID.randomUUID(), "monk"),
            new PlayerRoleValue(UUID.randomUUID(), "poisoner")));
        assertEquals(original, roundTrip(original));
    }

    @Test
    void grimoireRoundTripsWithMarks() {
        InformationValue original = InformationValue.grimoire(List.of(
            new GrimoireEntry(UUID.randomUUID(), "chef", "GOOD", "VILLAGER", true,
                List.of(new GrimoireMark(GrimoireMarkType.STATUS, "poisoned"))),
            new GrimoireEntry(UUID.randomUUID(), "poisoner", "BAD", "MINION", false, List.of())));
        assertEquals(original, roundTrip(original));
    }

    @Test
    void candidateRoleAndNoCandidateRoundTrip() {
        InformationValue candidate = InformationValue.candidateRole(
            List.of(UUID.randomUUID(), UUID.randomUUID()), "washerwoman");
        assertEquals(candidate, roundTrip(candidate));
        InformationValue none = InformationValue.candidateNoMatch();
        assertEquals(none, roundTrip(none));
    }

    @Test
    void simpleInformationValuesRoundTrip() {
        UUID player = UUID.randomUUID();
        for (InformationValue value : List.of(InformationValue.yesNo(true), InformationValue.integer(4),
                InformationValue.text("test"), InformationValue.role("chef"), InformationValue.team("GOOD"),
                InformationValue.archetype("VILLAGER"), InformationValue.player(player),
                InformationValue.players(List.of(player)), InformationValue.roles(List.of("chef", "monk")))) {
            assertEquals(value, roundTrip(value));
        }
    }

    @Test
    void receivedInformationRoundTripsAsAFlatTypedPacket() {
        var recipient = UUID.randomUUID();
        var subject = UUID.randomUUID();
        InformationValue original = InformationValue.receivedInformation(new ReceivedInformationValue(recipient,
            ObservationType.PLAYER_ROLE, InformationSubject.of(subject), InformationValue.role("chef"), "dreamer_info"));
        assertEquals(original, roundTrip(original));
    }

    private static InformationValue roundTrip(InformationValue value) {
        RegistryFriendlyByteBuf buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
        try {
            InformationValueCodec.CODEC.encode(buffer, value);
            return InformationValueCodec.CODEC.decode(buffer);
        } finally {
            buffer.release();
        }
    }
}
