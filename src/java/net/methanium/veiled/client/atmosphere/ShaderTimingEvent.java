package net.methanium.veiled.client.atmosphere;

import jdk.jfr.Category;
import jdk.jfr.DataAmount;
import jdk.jfr.Event;
import jdk.jfr.Label;
import jdk.jfr.Name;
import jdk.jfr.Timespan;

@Name("veiled.ShaderTiming")
@Label("Veiled shader timing")
@Category({"Veiled", "Rendering"})
final class ShaderTimingEvent extends Event {
    long pipeline;
    long frame;
    long view;
    int opticalEpoch;
    String scope;
    String stage;
    String workUnit;
    long work;
    @Timespan(Timespan.NANOSECONDS) long elapsedNanos;
    @Timespan(Timespan.NANOSECONDS) long limitNanos;
    @Timespan(Timespan.NANOSECONDS) long overshootNanos;
    @DataAmount(DataAmount.BYTES) long transferLimitBytes;
    @DataAmount(DataAmount.BYTES) long bytesReserved;
    @DataAmount(DataAmount.BYTES) long bytesSubmitted;
    @DataAmount(DataAmount.BYTES) long actorBytesUnconfirmed;
    int actorLimit;
    int actorsAdmitted;
    int actorsNotAdmitted;
    int transferDenied;
    boolean complete;
    String crossingPhase;
    String status;
}
