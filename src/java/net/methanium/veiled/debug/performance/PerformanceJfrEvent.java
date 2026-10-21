package net.methanium.veiled.debug.performance;

import jdk.jfr.Category;
import jdk.jfr.Event;
import jdk.jfr.Label;
import jdk.jfr.Name;

@Name("veiled.PerformanceStage")
@Label("Veiled Performance Stage")
@Category({"Veiled", "Performance"})
public final class PerformanceJfrEvent extends Event {
    @Label("Stage") public String stage;
    @Label("Work Units") public long workUnits;
    @Label("Outcome") public String outcome;
}
