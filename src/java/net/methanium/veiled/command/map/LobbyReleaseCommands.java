package net.methanium.veiled.command.map;

import net.methanium.veiled.config.model.LobbyStability;

import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.LongArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import net.methanium.veiled.command.CommandAccess;
import net.methanium.veiled.command.CommandManagers;
import net.methanium.veiled.command.CommandRunner;
import net.methanium.veiled.infrastructure.persistence.DurableWriteResult;
import net.methanium.veiled.server.lobby.LobbyReleaseAdministration;
import net.methanium.veiled.server.lobby.selection.LobbySelectionChange;
import net.methanium.veiled.server.lobby.selection.LobbySelectionDocument;
import net.methanium.veiled.server.runtime.VeiledPermissions;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.UuidArgument;
import net.minecraft.network.chat.Component;

import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

final class LobbyReleaseCommands {
    private static final int INVENTORY_PAGE_SIZE = net.methanium.veiled.network.view.setup.room.LobbyReleasePage.PAGE_SIZE;

    private LobbyReleaseCommands() {}

    static void register(LiteralArgumentBuilder<CommandSourceStack> root) {
        root.then(Commands.literal("create").requires(LobbyReleaseCommands::canAuthor)
            .then(Commands.argument("map", StringArgumentType.word()).then(Commands.argument("radius", DoubleArgumentType.doubleArg(1, 1024))
                .executes(context -> CommandRunner.run(context, "Create lobby workspace", () -> {
                    var source = context.getSource();
                    var admission = CommandManagers.require(source).mapOperations().createLobbyEditor(source.getPlayerOrException(),
                        word(context, "map"), DoubleArgumentType.getDouble(context, "radius"));
                    MapCreateCommands.reportAdmission(source, "Create lobby workspace", admission, null);
                })))));
        root.then(Commands.literal("fork").requires(LobbyReleaseCommands::canAuthor)
            .then(Commands.argument("source", StringArgumentType.word()).then(Commands.argument("target", StringArgumentType.word())
                .executes(context -> CommandRunner.run(context, "Fork lobby workspace", () -> {
                    var source = context.getSource();
                    var admission = CommandManagers.require(source).mapOperations().forkLobbyEditor(source.getPlayerOrException(),
                        word(context, "source"), word(context, "target"));
                    MapCreateCommands.reportAdmission(source, "Fork lobby workspace", admission, null);
                })))));
        root.then(Commands.literal("seal").requires(VeiledPermissions::canAdminister)
            .then(Commands.argument("map", StringArgumentType.word()).then(Commands.argument("revision", LongArgumentType.longArg(1))
                .then(Commands.argument("release", StringArgumentType.word()).executes(context -> CommandRunner.run(context, "Seal lobby release", () -> {
                    var operation = administration(context).sealLobbyRelease(word(context, "map"),
                        LongArgumentType.getLong(context, "revision"), word(context, "release"));
                    complete(context.getSource(), "Seal lobby release", operation, document ->
                        success(context.getSource(), "command.veiled.lobby.sealed", document.release().releaseId()));
                }))))));
        root.then(Commands.literal("select").requires(VeiledPermissions::canAdminister)
            .then(Commands.argument("release", StringArgumentType.word()).executes(context -> CommandRunner.run(context, "Select lobby release", () -> {
                var operation = administration(context).selectLobbyRelease(word(context, "release"));
                complete(context.getSource(), "Select lobby release", operation, selected ->
                    success(context.getSource(), "command.veiled.lobby.selected", selected.value().target().orElseThrow().releaseId()));
            }))));
        root.then(Commands.literal("disable").requires(VeiledPermissions::canAdminister)
            .executes(context -> changeSelection(context, new LobbySelectionChange.Disable(), "command.veiled.lobby.disabled")));
        root.then(Commands.literal("clear-selection").requires(VeiledPermissions::canAdminister)
            .executes(context -> changeSelection(context, new LobbySelectionChange.ClearTarget(), "command.veiled.lobby.selection_cleared")));
        root.then(Commands.literal("stability").requires(VeiledPermissions::canAdminister)
            .then(Commands.argument("milliseconds", LongArgumentType.longArg(1, LobbyStability.MAX_MILLIS))
                .executes(context -> {
                    long millis = LongArgumentType.getLong(context, "milliseconds");
                    return changeSelection(context, new LobbySelectionChange.UpdateStability(millis), "command.veiled.lobby.stability_updated", millis);
                })));
        root.then(Commands.literal("reconcile-selection").requires(VeiledPermissions::canAdminister)
            .then(Commands.argument("operation", UuidArgument.uuid()).executes(context -> CommandRunner.run(context, "Reconcile lobby selection", () -> {
                var operation = administration(context).reconcileSelection(UuidArgument.getUuid(context, "operation"));
                complete(context.getSource(), "Reconcile lobby selection", operation, selected ->
                    selectionReconciled(context.getSource(), selected.value()));
            }))));
        root.then(Commands.literal("reconcile-seal").requires(VeiledPermissions::canAdminister)
            .then(Commands.argument("release", StringArgumentType.word()).then(Commands.argument("operation", UuidArgument.uuid())
                .executes(context -> CommandRunner.run(context, "Reconcile lobby seal", () -> {
                    var operation = administration(context).reconcileSeal(word(context, "release"), UuidArgument.getUuid(context, "operation"));
                    complete(context.getSource(), "Reconcile lobby seal", operation, document ->
                        success(context.getSource(), "command.veiled.lobby.sealed", document.release().releaseId()));
                })))));
        root.then(inventory().then(rawManifestRecovery()));
    }

    private static int changeSelection(CommandContext<CommandSourceStack> context, LobbySelectionChange change,
            String message, Object... arguments) {
        return CommandRunner.run(context, "Change lobby restart selection", () -> {
            var operation = administration(context).changeSelection(change);
            complete(context.getSource(), "Change lobby restart selection", operation, selected ->
                success(context.getSource(), message, arguments));
        });
    }

    private static void selectionReconciled(CommandSourceStack source, LobbySelectionDocument document) {
        if (document.enabled()) {
            success(source, "command.veiled.lobby.selected", document.target().orElseThrow().releaseId());
        } else {
            success(source, document.target().isPresent() ? "command.veiled.lobby.disabled" : "command.veiled.lobby.selection_cleared");
        }
        success(source, "command.veiled.lobby.stability_updated", document.stabilityMillis());
    }

    private static LiteralArgumentBuilder<CommandSourceStack> inventory() {
        return Commands.literal("inventory").requires(VeiledPermissions::canAdminister)
            .executes(context -> CommandRunner.run(context, "Lobby release inventory", () -> showInventory(context, 1)))
            .then(Commands.argument("page", IntegerArgumentType.integer(1)).executes(context ->
                CommandRunner.run(context, "Lobby release inventory", () -> showInventory(context, IntegerArgumentType.getInteger(context, "page")))))
            .then(Commands.literal("rebuild").executes(context -> CommandRunner.run(context, "Rebuild lobby release inventory", () -> {
                var source = context.getSource();
                administration(context).rebuildInventory().whenComplete((snapshot, failure) -> source.getServer().execute(() -> {
                    if (failure != null) CommandRunner.reportFailure(source, "Rebuild lobby release inventory", failure);
                    else success(source, "command.veiled.lobby.inventory", snapshot.generation(), snapshot.entries().size(),
                        Component.translatable(snapshot.complete() ? "command.veiled.lobby.inventory_complete" : "command.veiled.lobby.inventory_incomplete"));
                }));
            })))
            .then(Commands.literal("inspect").then(Commands.argument("release", StringArgumentType.word())
                .executes(context -> CommandRunner.run(context, "Inspect lobby release", () -> {
                    var source = context.getSource();
                    administration(context).inspectRelease(word(context, "release")).whenComplete((document, failure) -> source.getServer().execute(() -> {
                        if (failure != null) {
                            CommandRunner.reportFailure(source, "Inspect lobby release", failure);
                        } else {
                            var identity = document.identity();
                            success(source, "command.veiled.lobby.inventory_verified", identity.releaseId(), identity.releaseManifestSha256(),
                                identity.templateId(), identity.metadataRevision(), identity.artifactRevision());
                        }
                    }));
                }))))
            .then(Commands.literal("retire").then(Commands.argument("release", StringArgumentType.word())
                .then(Commands.argument("digest", StringArgumentType.word()).then(Commands.argument("generation", LongArgumentType.longArg(0))
                    .executes(context -> CommandRunner.run(context, "Retire lobby release", () -> {
                        var operation = administration(context).retire(word(context, "release"), word(context, "digest"),
                            LongArgumentType.getLong(context, "generation"));
                        complete(context.getSource(), "Retire lobby release", operation, retired ->
                            success(context.getSource(), "command.veiled.lobby.inventory_retired", retired.identity().releaseId()));
                    }))))))
            .then(Commands.literal("reconcile").then(Commands.argument("operation", UuidArgument.uuid())
                .executes(context -> CommandRunner.run(context, "Reconcile lobby release retirement", () -> {
                    var operation = administration(context).reconcileRetirement(UuidArgument.getUuid(context, "operation"));
                    complete(context.getSource(), "Reconcile lobby release retirement", operation, retired ->
                        success(context.getSource(), "command.veiled.lobby.inventory_retired", retired.identity().releaseId()));
                }))));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> rawManifestRecovery() {
        return Commands.literal("recovery")
            .then(Commands.literal("inspect").then(Commands.argument("incident", UuidArgument.uuid())
                .executes(context -> CommandRunner.run(context, "Inspect invalid lobby manifest", () -> {
                    var source = context.getSource();
                    administration(context).inspectRawManifest(UuidArgument.getUuid(context, "incident"))
                        .whenComplete((evidence, failure) -> source.getServer().execute(() -> {
                            if (failure != null) CommandRunner.reportFailure(source, "Inspect invalid lobby manifest", failure);
                            else success(source, "command.veiled.lobby.manifest_evidence", evidence.basename(), evidence.byteLength(),
                                evidence.sha256(), evidence.inventoryGeneration(), evidence.diagnosticCode());
                        }));
                }))))
            .then(Commands.literal("quarantine").then(Commands.argument("incident", UuidArgument.uuid())
                .then(Commands.argument("digest", StringArgumentType.word()).then(Commands.argument("generation", LongArgumentType.longArg(0))
                    .executes(context -> CommandRunner.run(context, "Quarantine invalid lobby manifest", () -> {
                        var operation = administration(context).quarantineManifest(UuidArgument.getUuid(context, "incident"),
                            word(context, "digest"), LongArgumentType.getLong(context, "generation"));
                        complete(context.getSource(), "Quarantine invalid lobby manifest", operation, quarantined ->
                            success(context.getSource(), "command.veiled.lobby.manifest_quarantined", quarantined.evidence().basename()));
                    }))))))
            .then(Commands.literal("reconcile").then(Commands.argument("operation", UuidArgument.uuid())
                .executes(context -> CommandRunner.run(context, "Reconcile lobby manifest quarantine", () -> {
                    var operation = administration(context).reconcileManifestQuarantine(UuidArgument.getUuid(context, "operation"));
                    complete(context.getSource(), "Reconcile lobby manifest quarantine", operation, quarantined ->
                        success(context.getSource(), "command.veiled.lobby.manifest_quarantined", quarantined.evidence().basename()));
                }))));
    }

    private static void showInventory(CommandContext<CommandSourceStack> context, int page) {
        var administration = administration(context);
        var inventory = administration.inventory();
        var source = context.getSource();
        int pages = Math.max(1, Math.ceilDiv(inventory.entries().size(), INVENTORY_PAGE_SIZE));
        if (page > pages) {
            source.sendFailure(Component.translatable("command.veiled.lobby.inventory_invalid_page", pages));
            return;
        }

        success(source, "command.veiled.lobby.inventory", inventory.generation(), inventory.entries().size(),
            Component.translatable(inventory.complete() ? "command.veiled.lobby.inventory_complete" : "command.veiled.lobby.inventory_incomplete"));
        if (pages > 1) success(source, "command.veiled.lobby.inventory_page", page, pages);
        administration.unresolvedRetirement().ifPresent(operation ->
            source.sendFailure(Component.translatable("command.veiled.lobby.write_unresolved", operation.toString())));
        int start = (page - 1) * INVENTORY_PAGE_SIZE;
        int end = Math.min(start + INVENTORY_PAGE_SIZE, inventory.entries().size());
        for (var entry : inventory.entries().subList(start, end)) {
            var identity = entry.identity();
            if (identity == null) {
                success(source, "command.veiled.lobby.inventory_issue", entry.path().getFileName().toString(),
                    entry.diagnostic() + " " + entry.incidentId());
            } else {
                success(source, "command.veiled.lobby.inventory_release", identity.releaseId(), identity.releaseManifestSha256());
            }
        }
    }

    private static <T> void complete(CommandSourceStack source, String action, CompletableFuture<DurableWriteResult<T>> operation,
            Consumer<T> committed) {
        operation.whenComplete((result, failure) -> source.getServer().execute(() -> {
            if (failure != null) {
                CommandRunner.reportFailure(source, action, failure);
                return;
            }
            switch (result) {
                case DurableWriteResult.Committed<T> success -> committed.accept(success.value());
                case DurableWriteResult.NotCommitted<T> rejected -> CommandRunner.reportFailure(source, action, rejected.cause());
                case DurableWriteResult.Unresolved<T> unresolved -> {
                    net.methanium.veiled.Veiled.LOGGER.warn("{} requires reconciliation for {}", action, unresolved.attempt(), unresolved.cause());
                    source.sendFailure(Component.translatable("command.veiled.lobby.write_unresolved", unresolved.attempt().operationId().toString()));
                }
            }
            for (var warning : result.warnings()) {
                net.methanium.veiled.Veiled.LOGGER.warn("{} warning during {}", action, warning.operation(), warning.cause());
            }
        }));
    }

    private static LobbyReleaseAdministration administration(CommandContext<CommandSourceStack> context) {
        return CommandManagers.require(context.getSource()).lobbyReleaseAdministration();
    }

    private static boolean canAuthor(CommandSourceStack source) {
        return VeiledPermissions.canAdminister(source) && CommandAccess.canOpenEditor(source);
    }

    private static String word(CommandContext<CommandSourceStack> context, String argument) {
        return StringArgumentType.getString(context, argument);
    }

    private static void success(CommandSourceStack source, String key, Object... arguments) {
        source.sendSuccess(() -> Component.translatable(key, arguments), false);
    }
}
