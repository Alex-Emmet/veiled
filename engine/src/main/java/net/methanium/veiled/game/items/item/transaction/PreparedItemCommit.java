package net.methanium.veiled.game.items.item.transaction;

record PreparedItemCommit(ItemChanges changes, ItemIndexDelta indexes, ItemCustodyService.PreparedTransfer custody,
        PreparedItemCompanion companion) {}
