package net.methanium.veiled.client.screen.setup.room;

sealed interface RoomRoute {
    enum Section { LOBBY, MAP, ROLES, RULES, ACCESS }

    Section section();

    record Page(Section section) implements RoomRoute {}
    record Presets() implements RoomRoute {
        @Override public Section section() { return Section.LOBBY; }
    }
    record Options(RoomRoute origin) implements RoomRoute {
        @Override public Section section() { return origin.section(); }
    }
    record Setting(String id, RoomRoute origin) implements RoomRoute {
        @Override public Section section() { return Section.RULES; }
    }
    record Admissions(RoomRoute origin) implements RoomRoute {
        @Override public Section section() { return Section.ACCESS; }
    }
}
