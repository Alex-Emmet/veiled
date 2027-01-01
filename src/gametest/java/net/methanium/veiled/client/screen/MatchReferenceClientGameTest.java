package net.methanium.veiled.client.screen;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.client.session.*;
import net.methanium.veiled.client.setup.*;
import net.methanium.veiled.client.screen.book.workspace.ReferenceProtocolFixture;
import net.methanium.veiled.client.screen.book.workspace.BookAndLetterScreen;
import net.methanium.veiled.client.screen.book.workspace.BookAndLettersPanel;
import net.methanium.veiled.client.screen.letters.model.LetterKind;
import net.methanium.veiled.client.screen.letters.model.LetterModel;
import net.methanium.veiled.client.screen.setup.room.RoomInputRouter;
import net.methanium.veiled.client.screen.setup.room.RoomNavigation;

import net.methanium.veiled.client.screen.recap.MatchRecapScreen;
import net.methanium.veiled.client.screen.recap.RecapLink;
import net.methanium.veiled.client.screen.recap.RecapReferenceScreen;
import net.methanium.veiled.client.screen.recap.RecapTextRenderer;
import net.methanium.veiled.client.recap.ClientRecapPageSession.ReferenceState;
import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.game.mechanics.meeting.voting.state.EffectiveVoteState;
import net.methanium.veiled.game.mechanics.meeting.voting.state.VoteIntent;
import net.methanium.veiled.network.recap.RecapArchiveRow;
import net.methanium.veiled.network.recap.RecapArchiveSection;

import java.util.List;
import java.util.UUID;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.methanium.veiled.client.setup.ClientBookReferenceState;
import net.methanium.veiled.client.session.ClientGameState;
import net.methanium.veiled.game.session.state.MatchPhase;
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
import net.methanium.veiled.presentation.recap.model.*;

@SuppressWarnings("UnstableApiUsage")
public final class MatchReferenceClientGameTest implements FabricClientGameTest {
    private static final int INITIAL_HISTORY_TIMEOUT_TICKS = 30 * net.minecraft.SharedConstants.TICKS_PER_SECOND;

    @Override public void runTest(ClientGameTestContext context) {
        try (var world = context.worldBuilder().create()) {
            context.waitFor(client -> client.player != null && ClientBookReferenceState.viewForMatch(null) != null);
            context.runOnClient(client -> {
                var waiting = ClientBookReferenceState.viewForMatch(null);
                UUID matchId = UUID.randomUUID();
                var room = net.methanium.veiled.client.setup.ClientRoomState.view();
                net.methanium.veiled.client.setup.ClientRoomState.update(new RoomView(room.roomEpoch(), room.roomRevision() + 1, room.mode(),
                    RoomStage.MATCH_ACTIVE, PlayerSurface.ACTIVE_PARTICIPANT, room.capabilities(), room.configRevision(),
                    room.editorContextRevision(), room.rosterRevision(), room.publicRulesRevision(), room.players(), room.startStatus(),
                    matchId, null, room.waitingCycle(), room.selectionRevision()));
                var role = waiting.roles().stream().filter(candidate -> candidate.id().equals("chef")).findFirst().orElseThrow();
                var result = new GameResultView("GOOD", "test", "screen.veiled.result.title",
                    List.of(new FinalPlayerView(client.player.getUUID(), "ReferenceProbe", "chef", "chef", true)), List.of(), List.of());
                var game = new PlayerGameView(matchId, client.player.getUUID(), MatchPhase.GAME_END, 1, 0,
                    role, List.of(), true, false, 0, List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
                    waiting.baseRoster(), null, null, null, null, null, result);
                ClientGameState.update(game);
                var unavailable = new BookAndLetterScreen<>(client.player.containerMenu, client.player);
                client.gui.setScreen(unavailable);
                if (!models(unavailable).isEmpty()) throw new AssertionError("Live match used a waiting book reference");

                var active = new BookReferenceView(waiting.revision() + 1, waiting.baseRoster(), waiting.availableRoleIds(),
                    waiting.guaranteedRoleIds(), waiting.publicRoleRules(), waiting.roles());
                String effectiveTiming = "120s (2400 ticks)";
                var settings = new PublicMatchSettingsView(matchId, List.of(new PublicMatchSettingsView.Entry("freeDayTicks", effectiveTiming, effectiveTiming, effectiveTiming)));
                ReferenceProtocolFixture.receive(matchId, active, settings, null);
                var book = new BookAndLetterScreen<>(client.player.containerMenu, client.player);
                client.gui.setScreen(book);
                var roster = models(book).stream().filter(model -> model.kind() == LetterKind.RULES).findFirst().orElseThrow();
                var rulesText = roster.paragraphs().stream().flatMap(paragraph -> paragraph.spans().stream())
                    .map(span -> span.text().getString()).collect(java.util.stream.Collectors.joining("\n"));
                if (!rulesText.contains("120s") || rulesText.contains("2400 ticks"))
                    throw new AssertionError("Rules letter omitted the effective match settings");
                if (ClientBookReferenceState.viewForMatch(UUID.randomUUID()) != null)
                    throw new AssertionError("Reference accepted an unrelated match ID");

                ClientGameState.clearLiveSession();
                var returned = new BookReferenceView(active.revision() + 1, waiting.baseRoster(), waiting.availableRoleIds(),
                    waiting.guaranteedRoleIds(), waiting.publicRoleRules(), waiting.roles());
                ReferenceProtocolFixture.receive(BookReferencePayload.WAITING, returned, null, matchId);
                if (ClientBookReferenceState.viewForMatch(matchId) != active)
                    throw new AssertionError("Returning to waiting discarded the historical reference");
                net.methanium.veiled.client.recap.ClientMatchRecapStore.awaiting(matchId);
                var victory = new BookAndLetterScreen<>(client.player.containerMenu, client.player);
                client.gui.setScreen(victory);
                if (!models(victory).stream().map(LetterModel::kind).toList().equals(List.of(LetterKind.ROSTER, LetterKind.RULES, LetterKind.RESULT_RULES)))
                    throw new AssertionError("Victory book retained a duplicate summary or private live-match letters");
                var key = new net.methanium.veiled.presentation.recap.model.RecapKey(net.methanium.veiled.client.setup.ClientRoomState.view().roomEpoch(), matchId);
                net.methanium.veiled.client.recap.ClientMatchRecapStore.available(new net.methanium.veiled.network.recap.RecapAvailablePayload(
                    key, 999, 1, 1, net.methanium.veiled.network.recap.RecapDeliveryPurpose.LIVE_MATCH_END,
                    net.methanium.veiled.presentation.recap.model.PersonalResult.WIN, net.methanium.veiled.game.content.role.definition.Team.GOOD, false, true));
                if (client.gui.screen() instanceof MatchRecapScreen)
                    throw new AssertionError("A header opened the recap before return");
                victory = new BookAndLetterScreen<>(client.player.containerMenu, client.player);
                client.gui.setScreen(victory);
                var envelope = models(victory).stream().filter(model -> model.kind() == LetterKind.LAST_MATCH).findFirst().orElseThrow();
                if (!key.equals(envelope.recapKey())) throw new AssertionError("Last match envelope lost its recap identity");
                client.gui.setScreen(null);
                net.methanium.veiled.client.recap.ClientMatchRecapStore.clear();
            });
            verifyTransferredRecap(context, world);
            verifyPagedRecap(context, world);
        }
    }

    private static void verifyTransferredRecap(ClientGameTestContext context,
            net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext world) {
        var settings = context.computeOnClient(current -> net.methanium.veiled.client.recap.ClientMatchRecapStore.settings());
        String inventoryBinding = context.computeOnClient(current -> current.options.keyInventory.saveString());
        UUID match = UUID.randomUUID();
        var key = new net.methanium.veiled.presentation.recap.model.RecapKey(context.computeOnClient(current -> net.methanium.veiled.client.setup.ClientRoomState.view().roomEpoch()), match);
        try {
          var data = context.computeOnClient(client -> {
            net.methanium.veiled.client.recap.ClientMatchRecapStore.settings(new net.methanium.veiled.client.recap.RecapPresentationSettings(
                 java.time.Duration.ofSeconds(30), java.time.Duration.ofSeconds(30), true));
            var player = new net.methanium.veiled.presentation.recap.model.RecapPlayer(client.player.getUUID(), "[[role:saint|Saint]]", 0,
                "chef", "chef", net.methanium.veiled.game.content.role.definition.Team.GOOD, true, net.methanium.veiled.presentation.recap.model.PersonalResult.WIN);
            return new net.methanium.veiled.presentation.recap.model.MatchRecap(match, 1,
                new net.methanium.veiled.presentation.recap.model.RecapBounds(1, 1), net.methanium.veiled.game.content.role.definition.Team.GOOD, false, List.of(player),
                new net.methanium.veiled.presentation.recap.model.VictoryStory(net.methanium.veiled.presentation.recap.model.RecapMessage.of(
                    "result.veiled.ending.standard_good_no_instigator.title"), List.of(), List.of("standard_good_no_instigator")), historyRows(player.id()),
                  List.of(new net.methanium.veiled.presentation.recap.model.RecapRole("chef", "role.veiled.chef.name", "timing.veiled.starting",
                     "role.veiled.chef.ability", "", net.methanium.veiled.game.content.role.definition.Team.GOOD,
                      net.methanium.veiled.game.content.role.definition.RoleArchetype.VILLAGER, "VILLAGER")), java.util.Map.of("chance.mayor_redirect", "1/7"));
          });
          captureArchive(world, key, data);
          context.runOnClient(client -> {
            byte[] bytes = net.methanium.veiled.network.recap.RecapCodec.encode(data);
            String hash;
            try { hash = java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(bytes)); }
            catch (java.security.NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
            net.methanium.veiled.client.recap.ClientMatchRecapStore.awaiting(match);
            net.methanium.veiled.client.recap.ClientMatchRecapStore.available(new net.methanium.veiled.network.recap.RecapAvailablePayload(
                key, net.methanium.veiled.network.recap.RecapProtocol.SCHEMA_VERSION, 1, 2, net.methanium.veiled.network.recap.RecapDeliveryPurpose.LIVE_MATCH_END,
                data.players().getFirst().result(), data.winningTeam(), false, true));
            var request = net.methanium.veiled.client.recap.ClientMatchRecapStore.get(key).requestId();
            net.methanium.veiled.client.recap.ClientMatchRecapStore.manifest(new net.methanium.veiled.network.recap.RecapManifestPayload(key, 1, request, hash, 1, bytes.length));
            net.methanium.veiled.client.recap.ClientMatchRecapStore.fragment(new net.methanium.veiled.network.recap.RecapFragmentPayload(key, 1, request, hash, 0, bytes));
          });
          context.waitFor(current -> {
              var entry = net.methanium.veiled.client.recap.ClientMatchRecapStore.get(key);
              if (entry.failed()) throw new AssertionError("Recap transfer failed: " + entry.failureReason);
              return entry.recap != null;
          });
          context.runOnClient(client -> {
            if (client.gui.screen() instanceof MatchRecapScreen) throw new AssertionError("Decoded recap opened before WAITING");
            client.gui.setScreen(new BookAndLetterScreen<>(client.player.containerMenu, client.player));
            net.methanium.veiled.client.recap.ClientMatchRecapStore.lifecycleAccepted(new net.methanium.veiled.network.payload.match.MatchLifecyclePayload(
                match, 100, net.methanium.veiled.network.payload.match.MatchClientLifecycle.WAITING));
            net.methanium.veiled.client.recap.ClientMatchRecapStore.tick();
            var entry = net.methanium.veiled.client.recap.ClientMatchRecapStore.get(key);
            if (!(client.gui.screen() instanceof MatchRecapScreen screen))
                throw new AssertionError("Transferred recap did not become the active automatic result");
            var renderer = new RecapTextRenderer(entry.recap);
            var literalName = renderer.message(net.methanium.veiled.presentation.recap.model.RecapMessage.of("result.veiled.value.player",
                new net.methanium.veiled.presentation.recap.model.RecapMessage.Player(client.player.getUUID())));
            if (!literalName.getString().equals("[[role:saint|Saint]]")) throw new AssertionError("Player name was parsed as markup");
            literalName.getVisualOrderText().accept((index, style, codePoint) -> {
                if (style.getInsertion() != null) throw new AssertionError("Player name acquired a reference link");
                return true;
            });
            var wrappedReference = renderer.reference(new RecapLink.Role("chef"), "Historical role reference across wrapped lines");
            var wrapped = client.font.split(wrappedReference, 45);
            if (wrapped.size() < 2) throw new AssertionError("Reference fixture did not wrap");
            var hitLayout = new net.methanium.veiled.client.screen.recap.RecapLinkLayoutTestAccess();
            var clip = new net.methanium.veiled.client.recap.RecapTooltipViewport.Rect(10, 20, 45, client.font.lineHeight);
            hitLayout.line(client.font, wrapped.get(1), 10, 20, clip, renderer);
            if (!(hitLayout.at(10, 20) instanceof RecapLink.Role) || hitLayout.at(9, 20) != null
                    || hitLayout.at(10, 20 + client.font.lineHeight) != null)
                throw new AssertionError("Scrolled wrapped reference hit regions escaped the visible glyph clip");
            net.methanium.veiled.client.recap.ClientMatchRecapStore.unavailable(new net.methanium.veiled.network.recap.RecapUnavailablePayload(
                key, 1, UUID.randomUUID(), net.methanium.veiled.network.recap.RecapUnavailableReason.EXPIRED));
            if (entry.recap == null || entry.failed()) throw new AssertionError("Stale failure replaced verified content");
            if (renderer.references().role("saint").isPresent()) throw new AssertionError("Historical reference read a live role catalog");
            if (!renderer.markup("[[chance:mayor_redirect|May]]").getString().contains("1/7")) throw new AssertionError("Historical chance used build constants");
            var evil = renderer.reference(new RecapLink.Team(net.methanium.veiled.game.content.role.definition.Team.BAD), null);
            if (!(renderer.resolve(evil.getStyle().getInsertion()) instanceof RecapLink.Team)) throw new AssertionError("Evil team reference lost its typed link");
          });
          verifyHistoryScroll(context, key);
          context.runOnClient(client -> {
            var entry = net.methanium.veiled.client.recap.ClientMatchRecapStore.get(key);
            var screen = (MatchRecapScreen) client.gui.screen();
            var child = new RecapReferenceScreen(screen, new RecapLink.Role("chef"));
            RoomNavigation.openChild(child);
            net.methanium.veiled.client.recap.ClientMatchRecapStore.tick();
            if (client.gui.screen() != child || entry.automaticPresentation.state() != net.methanium.veiled.client.recap.RecapPresentationLease.State.SUSPENDED)
                throw new AssertionError("Reference child did not suspend its recap lease");
            var escape = new net.minecraft.client.input.KeyEvent(com.mojang.blaze3d.platform.InputConstants.KEY_ESCAPE, 0, 0);
            if (!RoomInputRouter.consume(child, escape) || !RoomInputRouter.consume(screen, escape))
                throw new AssertionError("Held reference Back input was not consumed");
            net.methanium.veiled.client.recap.ClientMatchRecapStore.tick();
            if (client.gui.screen() != screen || !net.methanium.veiled.client.recap.ClientMatchRecapStore.locked(key))
                throw new AssertionError("Returning from reference released the first display gate");
            client.options.keyInventory.setKey(com.mojang.blaze3d.platform.InputConstants.getKey("key.keyboard.p"));
            var close = new net.minecraft.client.input.KeyEvent(com.mojang.blaze3d.platform.InputConstants.KEY_P, 0, 0);
            screen.handleCloseKey(close);
            if (client.gui.screen() != screen) throw new AssertionError("Automatic Summary ignored its display gate");
            var gate = entry.gate();
            screen.resize(screen.width, screen.height);
            if (entry.gate() != gate) throw new AssertionError("Resize replaced the recap visit gate");
            entry.page = net.methanium.veiled.client.recap.RecapVisitGate.Page.HISTORY;
            entry.historyScroll = 12;
            net.methanium.veiled.client.recap.ClientMatchRecapStore.open(key);
            if (!entry.gate().locked(entry.page) || entry.page != net.methanium.veiled.client.recap.RecapVisitGate.Page.HISTORY || entry.historyScroll != 12)
                throw new AssertionError("Last match bypassed the unacknowledged History gate");
            ((MatchRecapScreen) client.gui.screen()).handleCloseKey(close);
            if (client.gui.screen() != screen) throw new AssertionError("Envelope released a mandatory gate");
            long now = System.nanoTime();
            entry.automaticPresentation.observe(now, entry.page, true);
            entry.automaticPresentation.observe(now + 31_000_000_000L, entry.page, true);
            screen.handleCloseKey(close);
            if (client.gui.screen() instanceof MatchRecapScreen) throw new AssertionError("Remapped inventory binding did not return to letters");
            net.methanium.veiled.client.recap.ClientMatchRecapStore.open(key);
            if (net.methanium.veiled.client.recap.ClientMatchRecapStore.locked(key)) throw new AssertionError("Acknowledged archive visit replayed its gate");
            var room = net.methanium.veiled.client.setup.ClientRoomState.view();
            try {
                MatchSetupClientGameTest.acceptNavigation(MatchSetupClientGameTest.privateProjection(room, room.roomRevision() + 1,
                    new SetupCapabilities(true, true, true, true), RoomStage.WAITING, PlayerSurface.PRIVATE_ROOM, room.players()));
                RoomNavigation.clear();
                ((MatchRecapScreen) client.gui.screen()).onClose();
                if (!(client.gui.screen() instanceof net.methanium.veiled.client.screen.book.workspace.LocalBookAndLetterScreen book)
                        || !RoomNavigation.permitted(book))
                    throw new AssertionError("Recap Back did not open the owned book after room root recreation");
                book.onClose();
                if (client.gui.screen() != RoomNavigation.root()) throw new AssertionError("Book Back lost the recreated room root");
            } finally {
                net.methanium.veiled.client.setup.ClientRoomState.clear();
                MatchSetupClientGameTest.acceptNavigation(room);
                RoomNavigation.clear();
            }
            var lease = entry.automaticPresentation;
            net.methanium.veiled.client.recap.ClientMatchRecapStore.available(new net.methanium.veiled.network.recap.RecapAvailablePayload(
                key, 999, 2, 2, net.methanium.veiled.network.recap.RecapDeliveryPurpose.LIVE_MATCH_END,
                data.players().getFirst().result(), data.winningTeam(), false, false));
            if (entry.automaticPresentation != lease || lease.pending() || entry.page != net.methanium.veiled.client.recap.RecapVisitGate.Page.HISTORY)
                throw new AssertionError("Higher revision reset acknowledgement or the selected page");
          });
        } finally {
          context.runOnClient(client -> {
            net.methanium.veiled.client.recap.ClientMatchRecapStore.settings(settings);
            client.options.keyInventory.setKey(com.mojang.blaze3d.platform.InputConstants.getKey(inventoryBinding));
            net.minecraft.client.KeyMapping.resetMapping();
            net.methanium.veiled.client.recap.ClientMatchRecapStore.clear(); client.gui.setScreen(null);
          });
        }
    }

    private static void verifyPagedRecap(ClientGameTestContext context,
            net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext world) {
        var key = new RecapKey(context.computeOnClient(client -> ClientRoomState.view().roomEpoch()), UUID.randomUUID());
        UUID player = context.computeOnClient(client -> client.player.getUUID());
        var team = net.methanium.veiled.game.content.role.definition.Team.GOOD;
        var players = new java.util.ArrayList<RecapPlayer>();
        players.add(new RecapPlayer(player, "Page viewer", 0, "chef", "chef", team, true, PersonalResult.WIN));
        for (int seat = 1; seat <= net.methanium.veiled.network.recap.RecapProtocol.MAX_PLAYERS; seat++) {
            players.add(new RecapPlayer(new UUID(0, seat), "Player " + seat, seat, "chef", "chef", team, true, PersonalResult.WIN));
        }
        var latePlayer = players.getLast();
        var roles = new java.util.ArrayList<RecapRole>();
        for (int i = 0; i < 40; i++) {
            roles.add(new RecapRole("probe_" + i, "role.veiled.chef.name", "role.veiled.chef.timing", "role.veiled.chef.ability", "", team,
                RoleArchetype.VILLAGER, RoleArchetype.VILLAGER.name()));
        }
        var lateRole = roles.getLast();
        var details = List.of(RecapMessage.of("result.veiled.history.start.actual",
            new RecapMessage.Player(latePlayer.id()), new RecapMessage.Role(lateRole.id())));
        var ballot = new BallotTooltipView(1, List.of(new BallotVoterView(latePlayer.id(), BallotEntryStatus.LOCKED,
            VoteIntent.YES, EffectiveVoteState.NO, List.of(RecapMessage.of("result.veiled.value.number", new RecapMessage.Number(9))))));
        var rows = new java.util.ArrayList<>(historyRows(player));
        var first = rows.getFirst();
        rows.set(0, new RecapRow(first.rowId(), first.section(), first.sentence(), details, java.util.Optional.of(ballot), List.of(1L)));
        var subtitle = new RecapSubtitle(RecapMessage.of("result.veiled.ending.standard_good_no_instigator.subtitle"), List.of(1L));
        var data = new MatchRecap(key.matchId(), MatchRecap.INITIAL_REVISION, new RecapBounds(1, 1), team, false,
            players, new VictoryStory(RecapMessage.of("result.veiled.ending.standard_good_no_instigator.title"),
                List.of(subtitle), List.of("standard_good_no_instigator")), rows, roles, java.util.Map.of("probe.setting", "captured"));
        captureArchive(world, key, data);
        context.waitFor(client -> {
            var entry = net.methanium.veiled.client.recap.ClientMatchRecapStore.get(key);
            if (entry != null && entry.failed()) throw new AssertionError("Oversized recap did not negotiate archive pages");
            return entry != null && entry.paged();
        });
        context.runOnClient(client -> {
            net.methanium.veiled.client.recap.ClientMatchRecapStore.open(key);
            var entry = net.methanium.veiled.client.recap.ClientMatchRecapStore.get(key);
            entry.page = net.methanium.veiled.client.recap.RecapVisitGate.Page.HISTORY;
        });
        context.waitFor(client -> {
            var entry = net.methanium.veiled.client.recap.ClientMatchRecapStore.get(key);
            if (entry.failed()) throw new AssertionError("Recap page transfer failed");
            return entry.recap.rows().size() >= 16;
        }, INITIAL_HISTORY_TIMEOUT_TICKS);
        var entry = context.computeOnClient(client -> net.methanium.veiled.client.recap.ClientMatchRecapStore.get(key));
        context.runOnClient(client -> {
            if (entry.recap.rows().getFirst().rowId() != 1 || entry.recap.players().size() >= players.size())
                throw new AssertionError("Recap did not produce a bounded history window");
            if (entry.loadEvent(1) != ReferenceState.LOADING)
                throw new AssertionError("Unfetched evidence was treated as empty");
        });
        context.waitFor(client -> {
            if (entry.failed()) throw new AssertionError("Recap event detail transfer failed");
            return entry.recap.rows().getFirst().equals(data.rows().getFirst())
                && entry.recap.story().equals(data.story()) && entry.recap.bounds().equals(data.bounds());
        });
        context.runOnClient(client -> {
            entry.loadReference(RecapArchiveSection.PLAYERS, latePlayer.id().toString());
            entry.loadReference(RecapArchiveSection.ROLES, lateRole.id());
            entry.loadReference(RecapArchiveSection.SETTINGS, "probe.setting");
        });
        context.waitFor(client -> entry.reference(RecapArchiveSection.PLAYERS, latePlayer.id().toString()) instanceof RecapArchiveRow.Player person
            && person.value().equals(latePlayer)
            && entry.reference(RecapArchiveSection.ROLES, lateRole.id()) instanceof RecapArchiveRow.Role role
            && role.value().equals(lateRole)
            && entry.reference(RecapArchiveSection.SETTINGS, "probe.setting") instanceof RecapArchiveRow.Setting setting
            && setting.value().equals("captured"));
        for (int boundary : List.of(32, 48)) {
            context.runOnClient(client -> entry.loadMore());
            context.waitFor(client -> {
                if (entry.failed()) throw new AssertionError("Recap continuation failed");
                return entry.recap.rows().getLast().rowId() >= boundary;
            });
        }
        context.runOnClient(client -> {
            if (entry.recap.rows().getFirst().rowId() <= 1) throw new AssertionError("Earlier recap rows were not evicted");
            if (entry.loadEvent(1) != ReferenceState.PRESENT)
                throw new AssertionError("Event identity stopped resolving after eviction");
            var screen = (MatchRecapScreen) client.gui.screen();
            screen.mouseScrolled(12, 12, 0, 500);
            screen.mouseScrolled(12, 12, 0, 1);
        });
        context.waitFor(client -> {
            if (entry.failed()) throw new AssertionError("Backward recap continuation failed");
            return entry.recap.rows().getFirst().equals(data.rows().getFirst());
        });
        Long anchor = context.computeOnClient(client -> {
            var screen = (MatchRecapScreen) client.gui.screen();
            screen.mouseScrolled(12, 12, 0, -4);
            return entry.historyAnchor;
        });
        if (anchor == null || anchor <= 1) throw new AssertionError("Recap did not record an advanced viewport");
        context.runOnClient(client -> {
            client.gui.setScreen(null);
            net.methanium.veiled.client.recap.ClientMatchRecapStore.open(key);
        });
        context.waitFor(client -> anchor.equals(entry.historyAnchor) && client.gui.screen() instanceof MatchRecapScreen);
        UUID previousRequest = context.computeOnClient(client -> entry.requestId());
        world.getServer().runOnServer(server -> net.methanium.veiled.server.ServerRuntime.get(server).recaps().disconnected(player));
        context.runOnClient(client -> entry.loadMore());
        context.waitFor(client -> entry.requestId() != null && !entry.requestId().equals(previousRequest)
            && entry.recap != null && entry.recap.rows().stream().anyMatch(row -> row.rowId() == anchor));
        context.runOnClient(client -> {
            net.methanium.veiled.client.recap.ClientMatchRecapStore.clear();
            client.gui.setScreen(null);
        });
    }

    private static void captureArchive(net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext world,
            RecapKey key, MatchRecap data) {
        world.getServer().runOnServer(server -> {
            try {
                var delivery = net.methanium.veiled.server.ServerRuntime.get(server).recaps();
                var field = delivery.getClass().getDeclaredField("archive");
                field.setAccessible(true);
                ((net.methanium.veiled.server.recap.MatchRecapArchive) field.get(delivery))
                    .capture(key, data, java.util.Set.of(data.players().getFirst().id()));
            } catch (ReflectiveOperationException failure) {
                throw new AssertionError(failure);
            }
        });
    }

    private static List<RecapRow> historyRows(UUID player) {
        var rows = new java.util.ArrayList<RecapRow>();
        rows.add(new RecapRow(1, new RecapSectionId(0, RecapSectionKind.STARTING, 1),
            RecapMessage.of("result.veiled.history.start.actual", new RecapMessage.Player(player), new RecapMessage.Role("chef")),
            List.of(), java.util.Optional.empty(), List.of(1L)));
        for (int i = 2; i <= 72; i++) {
            int round = (i - 2) / 6 + 1;
            var section = new RecapSectionId(round, RecapSectionKind.NIGHT, round + 1);
            rows.add(new RecapRow(i, section, RecapMessage.of("result.veiled.value.number", new RecapMessage.Number(i)),
                List.of(), java.util.Optional.empty(), List.of(1L)));
        }
        return List.copyOf(rows);
    }

    private static void verifyHistoryScroll(ClientGameTestContext context, RecapKey key) {
        var entry = context.computeOnClient(client -> {
            var recap = net.methanium.veiled.client.recap.ClientMatchRecapStore.get(key);
            recap.page = net.methanium.veiled.client.recap.RecapVisitGate.Page.HISTORY;
            return recap;
        });
        context.waitFor(client -> entry.historyAnchor != null);
        boolean capture = Boolean.getBoolean("veiled.captureRecapHistory");
        int steps = capture ? 36 : 1;
        for (int frame = 0; frame < steps; frame++) {
            if (!capture || frame >= 8 && frame < 26) context.runOnClient(client ->
                ((MatchRecapScreen) client.gui.screen()).mouseScrolled(12, 12, 0, -1.5));
            context.waitTick();
            if (capture) context.takeScreenshot("recap-history-frame-%04d".formatted(frame));
        }
        context.waitFor(client -> entry.historyAnchor != null && entry.historyAnchor > 1);
        Long anchor = context.computeOnClient(client -> {
            var screen = (MatchRecapScreen) client.gui.screen();
            Long row = entry.historyAnchor;
            screen.resize(Math.max(1, screen.width - 24), screen.height);
            return row;
        });
        context.waitTick();
        context.runOnClient(client -> {
            if (!java.util.Objects.equals(anchor, entry.historyAnchor))
                throw new AssertionError("Recap resize changed the history row anchor");
            entry.page = net.methanium.veiled.client.recap.RecapVisitGate.Page.SUMMARY;
            var screen = (MatchRecapScreen) client.gui.screen();
            screen.resize(client.getWindow().getGuiScaledWidth(), client.getWindow().getGuiScaledHeight());
        });
    }

    private static List<LetterModel> models(BookAndLetterScreen screen) {
        try {
            return net.methanium.veiled.client.screen.book.workspace.BookWorkspaceTestAccess.models(screen);
        } catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
    }
}
