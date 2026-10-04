package net.methanium.veiled.client.screen;

import net.methanium.veiled.network.view.MatchSetupIssueView;
import net.minecraft.network.chat.Component;

public final class MatchSetupIssueText {
    private MatchSetupIssueText() {}
    public static Component message(MatchSetupIssueView issue) {
        return Component.translatable("validation.veiled." + issue.code(), issue.arguments().toArray());
    }
}
