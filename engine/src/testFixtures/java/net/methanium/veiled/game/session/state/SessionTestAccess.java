package net.methanium.veiled.game.session.state;

public final class SessionTestAccess {
    private SessionTestAccess() {}
    public static void advanceRound(GameSession session) { session.advanceRound(); }
    public static void beginInitialNight(GameSession session, long tick) { session.beginInitialNightForTesting(tick); }
    public static void beginLaterNight(GameSession session, long tick) { session.beginLaterNightForTesting(tick); }
    public static void beginFreeDay(GameSession session, long tick) { session.beginFreeDayForTesting(tick); }
    public static void beginMeeting(GameSession session, long tick) { session.beginMeetingForTesting(tick); }
}
