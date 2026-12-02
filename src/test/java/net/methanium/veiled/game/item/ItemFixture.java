package net.methanium.veiled.game.item;

import net.methanium.veiled.game.items.item.transaction.*;

import java.util.UUID;
import net.methanium.veiled.game.items.item.transaction.ItemCustodyService;
import net.methanium.veiled.game.items.item.transaction.ItemService;

record ItemFixture(UUID match, UUID actor, ItemCustodyService custody, ItemService items) {
    static ItemFixture create() {
        var match = UUID.randomUUID();
        var actor = UUID.randomUUID();
        var custody = new ItemCustodyService();
        return new ItemFixture(match, actor, custody, new ItemService(match, custody));
    }
}
