package net.methanium.veiled.client.hosting;

import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.Supplier;
import net.methanium.veiled.client.screen.widgets.CyclingControl;
import net.methanium.veiled.client.screen.widgets.UiRect;
import net.methanium.veiled.hosting.protocol.admission.AdmissionPolicy;
import net.methanium.veiled.hosting.protocol.session.SharingMode;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;

final class HostLaunchOptions {
    private HostLaunchOptions() {}

    static Button sharing(Supplier<SharingMode> current, Consumer<SharingMode> choose, UiRect bounds) {
        return new CyclingControl<>(List.of(SharingMode.values()), current,
            value -> Component.translatable("hosting.veiled.sharing." + value.name().toLowerCase(Locale.ROOT)), choose, bounds).widget();
    }
    static Button admission(Supplier<AdmissionPolicy> current, Consumer<AdmissionPolicy> choose, UiRect bounds) {
        var button = new CyclingControl<>(List.of(AdmissionPolicy.values()), current,
            value -> Component.translatable("hosting.veiled.policy." + value.name().toLowerCase(Locale.ROOT)), choose, bounds).widget();
        button.setTooltip(Tooltip.create(Component.translatable("hosting.veiled.policy." + current.get().name().toLowerCase(Locale.ROOT) + ".description")));
        return button;
    }
}
