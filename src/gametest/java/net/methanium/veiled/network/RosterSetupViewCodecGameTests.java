package net.methanium.veiled.network;

import java.util.List;

import io.netty.buffer.Unpooled;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.methanium.veiled.network.view.RolePublicView;
import net.methanium.veiled.network.view.RoleSetupArchetypeView;
import net.methanium.veiled.network.view.RosterPresetOptionView;
import net.methanium.veiled.network.view.RoleSetupEntryView;
import net.methanium.veiled.network.view.RoleSetupIssueSeverity;
import net.methanium.veiled.network.view.RoleSetupIssueView;
import net.methanium.veiled.network.view.RosterSetupView;
import net.methanium.veiled.game.role.RoleArchetype;
import net.methanium.veiled.network.view.BadTeamMemberView;
import net.methanium.veiled.network.view.PlayerGameView;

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
            java.util.UUID.randomUUID(), java.util.UUID.randomUUID(), net.methanium.veiled.game.MatchPhase.NIGHT_SELECTION,
            0, 0L, new RolePublicView("test", "test", "test", "test", "test", "BAD", "ACCOMPLICE", 0, 0, 0), List.of(),
            true, false, 0, List.of(), List.of(), List.of(), List.of(member), List.of(), List.of(),
            new net.methanium.veiled.network.view.RosterConfigurationView(1, 1, 1, 1), null,
            new net.methanium.veiled.network.view.NominationView(false, 3,
                net.methanium.veiled.game.ability.TargetSpec.publicPlayer(true, true), List.of()),
            new net.methanium.veiled.network.view.TableLayoutView(0, 0),
            new net.methanium.veiled.network.view.MeetingPublicView(
                net.methanium.veiled.game.meeting.MeetingState.VOTING, null, List.of(), 0L, 0L),
            net.methanium.veiled.network.view.PrivateVoteView.inactive(), null
        );
        RegistryFriendlyByteBuf buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(),
            helper.getLevel().registryAccess());

        PlayerGameViewCodec.CODEC.encode(buffer, original);
        PlayerGameView decoded = PlayerGameViewCodec.CODEC.decode(buffer);

        if (!original.badTeamMembers().equals(decoded.badTeamMembers())) throw new AssertionError("Player game view codec changed bad-team members");
        if (!original.ownRole().equals(decoded.ownRole())) throw new AssertionError("Player game view codec changed own role text");
        helper.succeed();
    }
}
