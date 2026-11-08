package net.methanium.veiled.network;

import java.util.Set;
import io.netty.buffer.Unpooled;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.methanium.veiled.game.ContentCatalog;
import net.methanium.veiled.game.role.RosterConfiguration;
import net.methanium.veiled.game.role.RosterCounts;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.RegistryFriendlyByteBuf;

public final class BookReferenceViewCodecGameTests {
    @GameTest
    public void roundTripsEveryPublicReferenceField(GameTestHelper helper) {
        var original = BookReferenceProjector.project(42, ContentCatalog.fromRegistries(),
            new RosterConfiguration(new RosterCounts(5, 0, 1, 1), Set.of("chef", "imp", "baron")),
            java.util.List.of(), java.util.List.of(new net.methanium.veiled.network.view.PublicRoleRuleView(
                "martyr", "martyr_day", java.util.List.of(
                    net.methanium.veiled.network.view.PublicRuleArgumentView.number("day", 3)))));
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), helper.getLevel().registryAccess());
        try {
            BookReferenceViewCodec.CODEC.encode(buffer, original);
            var decoded = BookReferenceViewCodec.CODEC.decode(buffer);
            if (!original.equals(decoded)) throw new AssertionError("Book reference codec changed fields");
            for (var match : java.util.List.of(java.util.UUID.randomUUID(),
                    net.methanium.veiled.network.payload.documents.BookReferencePayload.WAITING)) {
                var settings = new net.methanium.veiled.network.view.PublicMatchSettingsView(match, java.util.List.of(
                    new net.methanium.veiled.network.view.PublicMatchSettingsView.Entry("freeDayTicks", "7m")));
                var payload = new net.methanium.veiled.network.payload.documents.BookReferencePayload(
                    new net.methanium.veiled.network.view.PublicReferenceDocument(
                        new net.methanium.veiled.network.view.ReferenceKey(java.util.UUID.randomUUID(), match), 7,
                        new net.methanium.veiled.network.view.PublicReferenceContent(original, settings, java.util.List.of())));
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
