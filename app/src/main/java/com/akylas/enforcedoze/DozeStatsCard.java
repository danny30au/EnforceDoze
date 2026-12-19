package com.akylas.enforcedoze;

/**
 * One immutable row of the Doze stats list: the summary header, a day separator, or a single Doze session.
 */
public sealed interface DozeStatsCard
        permits DozeStatsCard.Summary, DozeStatsCard.Day, DozeStatsCard.Session {

    record Summary(String totalTime, String sessions, String drainPerHour) implements DozeStatsCard {
    }

    record Day(String day) implements DozeStatsCard {
    }

    record Session(long startMs, long endMs, int drain, boolean maintenance) implements DozeStatsCard {
    }

    static DozeStatsCard summary(String totalTime, String sessions, String drainPerHour) {
        return new Summary(totalTime, sessions, drainPerHour);
    }

    static DozeStatsCard day(String day) {
        return new Day(day);
    }

    static DozeStatsCard session(long startMs, long endMs, int drain, boolean maintenance) {
        return new Session(startMs, endMs, drain, maintenance);
    }
}
