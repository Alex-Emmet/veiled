package net.methanium.veiled.network.view;

public record GameSettingEntryView(String id, String mapDefault, String overrideValue,
        String effectiveValue, String type) {
    public boolean overridden() { return overrideValue != null; }
}
