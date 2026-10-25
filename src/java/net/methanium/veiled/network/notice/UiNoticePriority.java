package net.methanium.veiled.network.notice;

public enum UiNoticePriority {
    INFORMATION(10), PHASE(20), NOMINATION(30), ROLE_ASSIGNMENT(40), PUBLIC_DECLARATION(45), LIFE_EVENT(50),
    REQUIRED_CHOICE(55), GAME_END(60), ERROR(70);

    private final int rank;
    UiNoticePriority(int rank) { this.rank = rank; }
    public int rank() { return rank; }
}
