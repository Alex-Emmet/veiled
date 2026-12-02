package net.methanium.veiled.client.screen.cartography.workspace;

import net.methanium.veiled.client.screen.*;

interface InspectorWidgets {
    static boolean integer(String value) {
        try { Integer.parseInt(value); return true; }
        catch (NumberFormatException failure) { return false; }
    }

    void caption(String text);
    void action(String translationKey, Runnable callback);
    void actionLiteral(String text, Runnable callback);
    void checked(Runnable callback);
    void rebuild();
    CartographyInspectorFields fields();
}
