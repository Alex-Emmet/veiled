package net.methanium.veiled.game.items.item.transaction;

import java.util.UUID;

record HolderChange(UUID itemId, UUID previousHolder, UUID nextHolder) {}
