package net.methanium.veiled.client.screen.book.reference;

import net.methanium.veiled.client.presentation.*;
import net.methanium.veiled.client.setup.*;

import java.util.UUID;
import java.util.function.Function;
import net.minecraft.network.chat.Component;
import net.methanium.veiled.client.setup.ClientBookReferenceState;
import net.methanium.veiled.client.presentation.VeiledRoleText;
import net.methanium.veiled.network.view.reference.BookReferenceView;
import net.methanium.veiled.network.view.gameplay.PlayerGameView;
import net.methanium.veiled.presentation.recap.model.MatchRecap;

public final class KnowledgeTextContext {
    private final Function<UUID, Component> players;
    private final Function<String, Component> roles;

    private KnowledgeTextContext(Function<UUID, Component> players, Function<String, Component> roles) {
        this.players = players;
        this.roles = roles;
    }

    public KnowledgeTextContext(MatchRecap recap, BookReferenceView reference) {
        this(id -> recap.players().stream().filter(player -> player.id().equals(id)).findFirst()
                .<Component>map(player -> Component.literal(player.name()))
                .orElseGet(() -> Component.literal(id.toString())),
            id -> reference.roles().stream().filter(role -> role.id().equals(id)).findFirst()
                .<Component>map(VeiledRoleText::roleName)
                .orElseGet(() -> Component.translatable("role.veiled." + id + ".name")));
    }

    public static KnowledgeTextContext live(PlayerGameView view) {
        return new KnowledgeTextContext(
            id -> view.players().stream().filter(player -> player.id().equals(id)).findFirst()
                .<Component>map(player -> Component.literal(player.name()))
                .orElseGet(() -> Component.literal(id.toString())),
            id -> ClientBookReferenceState.role(id).<Component>map(VeiledRoleText::roleName)
                .orElseGet(() -> Component.translatable("role.veiled." + id + ".name")));
    }

    Component player(UUID id) { return players.apply(id); }
    Component role(String id) { return roles.apply(id); }
}
