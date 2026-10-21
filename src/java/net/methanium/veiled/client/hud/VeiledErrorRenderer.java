package net.methanium.veiled.client.hud;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

/** Shared text layout and ID-bound acknowledgement control for panels and the inbox. */
public final class VeiledErrorRenderer {
    private VeiledErrorRenderer() {}

    public static List<FormattedCharSequence> lines(Font font, ClientUiState.ErrorNotice notice, int width) {
        var lines = new ArrayList<FormattedCharSequence>();
        lines.addAll(font.split(notice.operation(), width));
        lines.add(FormattedCharSequence.EMPTY);
        lines.addAll(font.split(notice.summary(), width));
        for (var detail : notice.details()) {
            lines.add(FormattedCharSequence.EMPTY);
            lines.addAll(font.split(detail, width));
        }
        return List.copyOf(lines);
    }

    public static Button dismissButton(long noticeId, int x, int y, int width, Runnable afterDismiss) {
        return Button.builder(Component.translatable("hud.veiled.notification.dismiss"), ignored -> {
            ClientUiState.dismissError(noticeId);
            afterDismiss.run();
        }).bounds(x, y, width, 20).build();
    }
}
