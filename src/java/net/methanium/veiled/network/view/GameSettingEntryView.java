package net.methanium.veiled.network.view;

public record GameSettingEntryView(String id, String mapDefault, String overrideValue,
        String effectiveValue, String type, String inputValue, String mapDefaultInputValue) {
    public boolean overridden() { return overrideValue != null; }
}
