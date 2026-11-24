package net.methanium.veiled.network.recap;

public enum RecapArchiveSection {
    PLAYERS(1),
    ROLES(2),
    SETTINGS(3),
    TITLE(4),
    SUBTITLES(5),
    ENDING_RULES(6),
    CONTRIBUTIONS(7),
    EDGES(8),
    TITLE_PLAN(9),
    TIMELINE(10),
    TIMELINE_DETAILS(11),
    TIMELINE_EVIDENCE(12),
    BALLOT_VOTERS(13),
    BALLOT_REASONS(14),
    PUBLIC_ACTIONS(15),
    PUBLIC_DECLARATIONS(16),
    PUBLIC_DEATHS(17),
    METADATA(18),
    SUBTITLE_EVIDENCE(19),
    CONTRIBUTION_SUBJECTS(20),
    CONTRIBUTION_EVIDENCE(21),
    TITLE_PLAN_CONTRIBUTIONS(22),
    TITLE_PLAN_ENDING_RULES(23),
    TITLE_PLAN_EVIDENCE(24);

    private final int tag;

    RecapArchiveSection(int tag) {
        this.tag = tag;
    }

    public int tag() {
        return tag;
    }
}
