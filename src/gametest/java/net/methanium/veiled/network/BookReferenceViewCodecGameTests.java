package net.methanium.veiled.network;

import net.methanium.veiled.game.content.*;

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


import java.util.Set;
import io.netty.buffer.Unpooled;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.methanium.veiled.game.content.ContentCatalog;
import net.methanium.veiled.game.content.role.roster.model.RosterConfiguration;
import net.methanium.veiled.game.content.role.roster.model.RosterCounts;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.RegistryFriendlyByteBuf;

public final class BookReferenceViewCodecGameTests {
    @GameTest
    public void roundTripsEveryPublicReferenceField(GameTestHelper helper) {
        var original = BookReferenceProjector.project(42, ContentCatalog.fromRegistries(),
            new RosterConfiguration(new RosterCounts(5, 0, 1, 1), Set.of("chef", "imp", "baron")),
            java.util.List.of(), java.util.List.of(new net.methanium.veiled.network.view.reference.PublicRoleRuleView(
                "martyr", "martyr_day", java.util.List.of(
                    net.methanium.veiled.network.view.reference.PublicRuleArgumentView.number("day", 3)))));
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), helper.getLevel().registryAccess());
        try {
            BookReferenceViewCodec.CODEC.encode(buffer, original);
            var decoded = BookReferenceViewCodec.CODEC.decode(buffer);
            if (!original.equals(decoded)) throw new AssertionError("Book reference codec changed fields");
            for (var match : java.util.List.of(java.util.UUID.randomUUID(),
                    net.methanium.veiled.network.payload.documents.BookReferencePayload.WAITING)) {
                var settings = new net.methanium.veiled.network.view.reference.PublicMatchSettingsView(match, java.util.List.of(
                    new net.methanium.veiled.network.view.reference.PublicMatchSettingsView.Entry("freeDayTicks", "7m")));
                var payload = new net.methanium.veiled.network.payload.documents.BookReferencePayload(
                    new net.methanium.veiled.network.view.reference.PublicReferenceDocument(
                        new net.methanium.veiled.network.view.reference.ReferenceKey(java.util.UUID.randomUUID(), match), 7,
                        new net.methanium.veiled.network.view.reference.PublicReferenceContent(original, settings, java.util.List.of())));
                net.methanium.veiled.network.payload.documents.BookReferencePayload.CODEC.encode(buffer, payload);
                helper.assertTrue(payload.equals(net.methanium.veiled.network.payload.documents.BookReferencePayload.CODEC.decode(buffer)),
                    "Book payload must preserve match identity and effective public settings");
            }
        } finally {
            buffer.release();
        }
        helper.succeed();
    }
}
