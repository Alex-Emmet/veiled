package net.methanium.veiled.client.screen;

interface InspectorWidgets {
    void caption(String text);
    void action(String translationKey, Runnable callback);
    void actionLiteral(String text, Runnable callback);
    void checked(Runnable callback);
    void rebuild();
    CartographyInspectorFields fields();
}
