package net.methanium.veiled.client.atmosphere;

import jdk.jfr.Category;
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
}
