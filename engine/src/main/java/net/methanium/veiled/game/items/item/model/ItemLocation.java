package net.methanium.veiled.game.items.item.model;

import net.methanium.veiled.game.items.item.*;

import java.util.UUID;

public sealed interface ItemLocation permits ItemLocation.Held, ItemLocation.Contained,
        ItemLocation.Ground, ItemLocation.Cursor, ItemLocation.Mail, ItemLocation.Delivery,
        ItemLocation.Placed, ItemLocation.Consumed {

    record Held(UUID playerId, int slot) implements ItemLocation {
        public Held {
            if (playerId == null || slot < 0) throw new IllegalArgumentException("Invalid held location");
        }
    }

    record Contained(UUID parentItemId, int slot) implements ItemLocation {
        public Contained {
            if (parentItemId == null || slot < 0) throw new IllegalArgumentException("Invalid contained location");
        }
    }

    record Ground(UUID entityId) implements ItemLocation {
        public Ground {
            if (entityId == null) throw new IllegalArgumentException("Missing ground entity ID");
        }
    }

    record Cursor(UUID playerId, int containerId) implements ItemLocation {
        public Cursor {
            if (playerId == null || containerId < 0) throw new IllegalArgumentException("Invalid cursor location");
        }
    }

    record Mail(UUID recipientId) implements ItemLocation {
        public Mail {
            if (recipientId == null) throw new IllegalArgumentException("Missing mail recipient");
        }
    }

    record Delivery(UUID recipientId, DeliveryTarget target) implements ItemLocation {
        public Delivery(UUID recipientId) {
            this(recipientId, new DeliveryTarget.AtHouse(recipientId));
        }

        public Delivery {
            if (recipientId == null || target == null) throw new IllegalArgumentException("Missing delivery target");
            UUID targetPlayer = switch (target) {
                case DeliveryTarget.AtPlayer atPlayer -> atPlayer.playerId();
                case DeliveryTarget.AtHouse atHouse -> atHouse.playerId();
                case DeliveryTarget.ReservedSlot reserved -> reserved.playerId();
            };
            if (!recipientId.equals(targetPlayer)) throw new IllegalArgumentException("Delivery recipient mismatch");
        }
    }

    enum Face { DOWN, UP, NORTH, SOUTH, WEST, EAST }

    record Mount(int x, int y, int z) {
        public static final int RESOLUTION = 4096;

        public Mount {
            if (!insideCell(x) || !insideCell(y) || !insideCell(z)) throw new IllegalArgumentException("Invalid mount offset");
        }

        private static boolean insideCell(int axis) {
            return axis >= 0 && axis < RESOLUTION;
        }
    }

    record Placed(String worldId, int x, int y, int z, Face face, Mount mount) implements ItemLocation {
        public Placed(String worldId, int x, int y, int z, Face face) {
            this(worldId, x, y, z, face, null);
        }

        public Placed(String worldId, int x, int y, int z) {
            this(worldId, x, y, z, Face.UP);
        }

        public Placed {
            if (worldId == null || worldId.isBlank() || face == null) {
                throw new IllegalArgumentException("Missing placed-item world or face");
            }
        }
    }

    record Consumed() implements ItemLocation {}
}
