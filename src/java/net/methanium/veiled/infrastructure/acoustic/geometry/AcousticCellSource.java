package net.methanium.veiled.infrastructure.acoustic.geometry;

import net.minecraft.core.BlockPos;

public interface AcousticCellSource {
    AcousticBounds bounds();
    Sample sampleAt(BlockPos position);

    default Sample sampleOnWorker(BlockPos position) { return sampleAt(position); }

    sealed interface Sample permits Ready, Pending {}

    enum Pending implements Sample { INSTANCE }

    record Ready(AcousticCellType type, PortalDescriptor portal) implements Sample {
        private static final Ready AIR = new Ready(AcousticCellType.AIR, null);
        private static final Ready WATER = new Ready(AcousticCellType.WATER, null);
        private static final Ready BORDER = new Ready(AcousticCellType.ROOM_BORDER, null);
        public static final Ready SOLID = new Ready(AcousticCellType.SOLID, null);

        public static Ready of(AcousticCellType type, PortalDescriptor portal) {
            return switch (type) {
                case AIR -> AIR;
                case WATER -> WATER;
                case ROOM_BORDER -> BORDER;
                case SOLID -> SOLID;
                case PORTAL -> new Ready(type, portal);
            };
        }
    }
}
