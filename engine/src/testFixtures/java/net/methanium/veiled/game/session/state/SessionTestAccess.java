package net.methanium.veiled.game.session.state;

public final class SessionTestAccess {
    private SessionTestAccess() {}
    public static void advanceRound(GameSession session) { session.advanceRound(); }
    public static void beginInitialNight(GameSession session, long tick) { session.beginInitialNightForTesting(tick); }
    public static void beginLaterNight(GameSession session, long tick) { session.beginLaterNightForTesting(tick); }
    public static void beginLunaticNight(GameSession session) {
        session.absentGoodRoles().initialize();
        session.lunaticObservations().initialize();
        beginLaterNight(session, 0);
    }
    public static void beginFreeDay(GameSession session, long tick) { session.beginFreeDayForTesting(tick); }
    public static void beginMeeting(GameSession session, long tick) { session.beginMeetingForTesting(tick); }

    public static void finishMorning(GameSession session) {
        for (int i = 0; i < 200; i++) {
            if (session.phase() == MatchPhase.FREE_DAY || session.phase() == MatchPhase.GAME_END) return;
            session.tick(session.sampledServerTick() + 1);
        }
        throw new AssertionError("Morning did not finish");
    }
}
