package net.methanium.veiled.client.atmosphere;

import jdk.jfr.Category;
import jdk.jfr.Event;
import jdk.jfr.Label;
import jdk.jfr.Name;

@Name("veiled.ShaderTimingLoss")
@Label("Veiled shader timing loss")
@Category({"Veiled", "Rendering"})
final class ShaderTimingLossEvent extends Event {
    long pipeline;
    long frame;
    String scope;
    int skipped;
    int aborted;
    int unread;
}
