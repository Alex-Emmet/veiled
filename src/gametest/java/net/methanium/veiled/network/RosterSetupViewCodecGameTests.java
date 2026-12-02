package net.methanium.veiled.network;

import net.methanium.veiled.game.session.state.*;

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



import java.util.List;
import net.methanium.veiled.network.view.gameplay.participant.PrivatePlayerView;

import io.netty.buffer.Unpooled;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.methanium.veiled.network.view.gameplay.publicview.RolePublicView;
import net.methanium.veiled.network.view.setup.roster.RoleSetupArchetypeView;
import net.methanium.veiled.network.view.setup.roster.RosterPresetOptionView;
import net.methanium.veiled.network.view.setup.roster.RoleSetupEntryView;
import net.methanium.veiled.network.view.setup.roster.RoleSetupIssueSeverity;
import net.methanium.veiled.network.view.setup.roster.RoleSetupIssueView;
import net.methanium.veiled.network.view.setup.roster.RosterSetupView;
import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.network.view.gameplay.participant.BadTeamMemberView;
import net.methanium.veiled.network.view.gameplay.PlayerGameView;

public final class RosterSetupViewCodecGameTests {
    @GameTest
    public void roundTripsEveryRoleSetupField(GameTestHelper helper) {
        RolePublicView role = new RolePublicView("test", "role.test.name", "role.test.timing",
            "role.test.ability", "role.test.after_death", "GOOD", "VILLAGER", 2, 4, 3);
        RosterSetupView original = new RosterSetupView(42L, "auto_standard", 10,
            List.of(new RosterPresetOptionView("auto_standard", true, List.of(5, 10, 15))),
            List.of(new RoleSetupArchetypeView("VILLAGER", 6, 11)),
            List.of(new RoleSetupEntryView(role, true, false, false)),
            List.of(new RoleSetupIssueView(RoleSetupIssueSeverity.ERROR, "roster.player_count", List.of("6", "5")),
                new RoleSetupIssueView(RoleSetupIssueSeverity.WARNING,
                    "roster.synergy.minimum_players.unusable.guaranteed", List.of("scarlet_woman", "5"))));
        RegistryFriendlyByteBuf buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(),
            helper.getLevel().registryAccess());

        RosterSetupViewCodec.CODEC.encode(buffer, original);
        RosterSetupView decoded = RosterSetupViewCodec.CODEC.decode(buffer);

        if (!original.equals(decoded)) throw new AssertionError("Role setup view codec changed fields");
        helper.assertTrue(!decoded.valid(), "Errors must remain blocking alongside warnings");
        var warningOnly = new RosterSetupView(43L, null, 4, List.of(), List.of(), List.of(),
            List.of(original.issues().getLast()));
        RosterSetupViewCodec.CODEC.encode(buffer, warningOnly);
        helper.assertTrue(RosterSetupViewCodec.CODEC.decode(buffer).valid(), "Warnings alone must remain valid");
        buffer.release();
        helper.succeed();
    }

    @GameTest
    public void roundTripsBadTeamMembers(GameTestHelper helper) {
        var member = new BadTeamMemberView(java.util.UUID.randomUUID(), RoleArchetype.INSTIGATOR);
        PlayerGameView original = new PlayerGameView(
            java.util.UUID.randomUUID(), java.util.UUID.randomUUID(), net.methanium.veiled.game.session.state.MatchPhase.NIGHT_SELECTION,
            0, 0L, new RolePublicView("test", "test", "test", "test", "test", "BAD", "ACCOMPLICE", 0, 0, 0), List.of(),
            true, false, 0, List.of(), List.of(), List.of(), List.of(member), List.of(), List.of(),
            new net.methanium.veiled.network.view.setup.roster.RosterConfigurationView(1, 1, 1, 1), null,
            new net.methanium.veiled.network.view.gameplay.participant.NominationView(false, 3,
                net.methanium.veiled.game.mechanics.ability.target.TargetSpec.publicPlayer(true, true), List.of()),
            new net.methanium.veiled.network.view.gameplay.publicview.TableLayoutView(0, 0),
            new net.methanium.veiled.network.view.gameplay.publicview.MeetingPublicView(
                net.methanium.veiled.game.mechanics.meeting.MeetingState.VOTING, null, List.of(), 0L, 0L),
            net.methanium.veiled.network.view.gameplay.participant.PrivateVoteView.inactive(), null
        );
        RegistryFriendlyByteBuf buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(),
            helper.getLevel().registryAccess());

        var own = new PrivatePlayerView(original.matchId(), 1, 1, 0, original.selfId(), original.ownRole(),
            original.ownWinConditions(), original.alive(), original.nightReady(), original.deadYesVotesRemaining(),
            original.abilities(), original.prompts(), original.knowledge(), original.badTeamMembers(),
            original.requiredPosition(), original.nomination(), original.earlyEndVote(), original.vote(), original.roleState());
        var codec = net.methanium.veiled.network.payload.match.PrivatePlayerViewPayload.CODEC;
        try {
            codec.encode(buffer, new net.methanium.veiled.network.payload.match.PrivatePlayerViewPayload(own));
            var decoded = codec.decode(buffer).view();
            helper.assertTrue(own.equals(decoded) && buffer.readableBytes() == 0, "Private payload changed bad-team members or own role");
            helper.succeed();
        } finally {
            buffer.release();
        }
    }
}
