package net.methanium.veiled.server;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.methanium.veiled.game.MatchId;
import net.methanium.veiled.game.role.RoleRoster;
import net.methanium.veiled.game.role.RosterConfiguration;
import net.methanium.veiled.game.role.RosterCounts;
import net.methanium.veiled.game.setup.MatchSetupPlan;
import net.methanium.veiled.map.CircularPlayArea;
import net.methanium.veiled.map.MapDefinition;
import net.methanium.veiled.map.PositionRegion;
import net.methanium.veiled.map.RuntimeMap;
import net.methanium.veiled.world.PreparedMatchRuntime;
import net.methanium.veiled.world.WorldPurpose;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;

public final class HitmanReferenceLifecycleGameTests {
    @GameTest(maxTicks = 50000)
    public void hitmanContractGuaranteeFollowsMatchLifecycle(GameTestHelper helper) {
        var manager = ServerRuntime.get(helper.getLevel().getServer());
        ServerPlayer player = helper.makeMockServerPlayerInLevel();
        String id = "hitman_ref_" + UUID.randomUUID().toString().replace("-", "");
        var origin = new PositionRegion(0, 80, 0, 0, 0, 1);
        manager.worldHost.createNewEditorWorldAsync(id, player.getUUID(), 3).thenCompose(editor ->
            manager.worldHost.prepareEditorWorld(editor).thenApply(ignored -> editor))
            .whenComplete((editor, failure) -> helper.runAfterDelay(1, () -> {
                try {
                    if (failure != null) throw new IllegalStateException("Editor preparation failed", failure);
                    checkReferenceLifecycle(helper, manager, player, id, editor);
                } catch (Throwable error) { helper.fail(error.toString()); }
            }));
    }

    private static void checkReferenceLifecycle(GameTestHelper helper, GameManager manager, ServerPlayer player,
            String id, net.methanium.veiled.map.RuntimeMap editor) {
        try {
            var spawn = manager.worldHost.finishNewEditorWorld(editor);
            var participants = List.of(player.getUUID(), UUID.randomUUID(), UUID.randomUUID());
            var map = new MapDefinition(MapDefinition.CURRENT_SCHEMA, id, id, id,
                new CircularPlayArea(spawn.x(), spawn.z(), 3), spawn,
                participants.stream().map(idValue -> new net.methanium.veiled.map.PlayerSlot(spawn, spawn)).toList(), List.of(spawn),
                net.methanium.veiled.config.GameConfigs.standard(), 1);
            var grid = new net.methanium.veiled.acoustic.AcousticGrid(0, 0, 0, 0, 0, 0);
            var rooms = new net.methanium.veiled.acoustic.NightRoomIndexBuilder(grid);
            rooms.step(1);
            var topology = new net.methanium.veiled.acoustic.AcousticTopology(grid, rooms.finish(), List.of(), List.of());
            // The editor runtime keeps its EDIT lease so cleanup can release it through the host.
            var matchWorld = new RuntimeMap(map, editor.runtimeId(), editor.level(), WorldPurpose.MATCH);
            var prepared = new PreparedMatchRuntime(matchWorld,
                new net.methanium.veiled.acoustic.AcousticRuntime(editor.level(), topology),
                new net.methanium.veiled.position.RuntimePositionPlan(Map.of(0, new net.methanium.veiled.acoustic.AcousticRoomId(0))));
            // Monk is possible but never mathematically guaranteed in this roster.
            var roster = new RosterConfiguration(new RosterCounts(1, 0, 1, 1), Set.of("chef", "monk", "soldier", "poisoner", "imp"));
            var setupPlan = new MatchSetupPlan(List.of("monk"));
            var session = manager.sessions.create(MatchId.create(), map.gameDefaults(), roster,
                participants, Set.of(player.getUUID()), Map.of(player.getUUID(), "HitmanProbe"),
                prepared, new RoleRoster(Map.of(), List.of(), roster.publicCounts()), setupPlan, 1);
            try {
                var before = manager.configuration.bookReferenceView();
                helper.assertTrue(!before.guaranteedRoleIds().contains("monk"),
                    "Waiting book must not guarantee the contract role");

                manager.startup.activeMatch = new MatchStartupCoordinator.ActiveMatch(session, prepared);
                manager.configuration.publishBookReference();
                var active = manager.configuration.bookReferenceView();
                helper.assertTrue(active.guaranteedRoleIds().contains("monk"),
                    "Active match must guarantee the public Hitman contract role");
                helper.assertTrue(active.revision() > before.revision(),
                    "Starting the match must invalidate the cached book reference");

                manager.startup.activeMatch = null;
                manager.configuration.publishBookReference();
                var after = manager.configuration.bookReferenceView();
                helper.assertTrue(!after.guaranteedRoleIds().contains("monk"),
                    "Shutdown must remove the setup-only Hitman guarantee");
                helper.assertTrue(after.revision() > active.revision(),
                    "Shutting down must invalidate the cached book reference again");
            } finally {
                manager.startup.activeMatch = null;
                manager.configuration.publishBookReference();
            }
            manager.worldHost.release(editor);
            player.discard();
            helper.succeed();
        } catch (Throwable error) {
            try { manager.worldHost.release(editor); }
            catch (Throwable cleanup) { error.addSuppressed(cleanup); }
            player.discard();
            helper.fail(error.toString());
        }
    }
}
