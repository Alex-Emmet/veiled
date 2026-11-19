package net.methanium.veiled.client.screen.setup.settings;

import java.util.List;
import net.methanium.veiled.network.payload.setup.settings.ApplyGameSettingOverridesPayload;

public final class SettingsScreenTestAccess {
    private SettingsScreenTestAccess() {}

    public static List<ApplyGameSettingOverridesPayload.Change> changes(GameSettingListScreen screen) {
        return screen.draft.changes();
    }

    public static boolean empty(GameSettingListScreen screen) {
        return screen.draft.empty();
    }
}
