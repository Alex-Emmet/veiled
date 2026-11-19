package net.methanium.veiled.infrastructure.acoustic.geometry;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;

public final class AcousticGeometryAssertions {
    private AcousticGeometryAssertions() {}

    public static void assertSameCellsAndRooms(AcousticTopology expected, AcousticTopology actual) {
        assertArrayEquals(expected.grid().copyEncodedCells(), actual.grid().copyEncodedCells());
        assertArrayEquals(expected.nightRooms().copyRooms(), actual.nightRooms().copyRooms());
    }
}
