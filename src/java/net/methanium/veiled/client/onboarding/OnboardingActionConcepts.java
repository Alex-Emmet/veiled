package net.methanium.veiled.client.onboarding;

import java.util.Set;
import net.methanium.veiled.game.mechanics.ability.target.TargetInputKind;
import net.methanium.veiled.network.view.gameplay.participant.AbilityView;

public final class OnboardingActionConcepts {
    private OnboardingActionConcepts() {}

    public static Set<String> visible(AbilityView ability, boolean selectorOpen) {
        if ("hydra_consensus".equals(ability.id()) && "kill".equals(ability.presentationId()))
            return Set.of("ability.agreement");
        if (selectorOpen && "misdirector_redirect".equals(ability.id()) && "curse".equals(ability.presentationId())
                && ability.targetSpec() != null && ability.targetSpec().kind() == TargetInputKind.PLAYER_LIST)
            return Set.of("target.ordered");
        return Set.of();
    }

    public static boolean changesCountedVote(String roleId) {
        return Set.of("butler", "doubter", "ballot_thief", "zealot").contains(roleId);
    }

    public static Set<String> visiblePrompt(net.methanium.veiled.network.view.gameplay.participant.PendingPromptView prompt) {
        return prompt.canAnswer() && "hydra_consensus".equals(prompt.abilityId()) && "kill".equals(prompt.presentationId())
            ? Set.of("ability.agreement") : Set.of();
    }

    public static boolean tooltipVisible(net.minecraft.client.gui.components.AbstractWidget widget) {
        var holder = ((net.methanium.veiled.mixin.client.presentation.WidgetTooltipAccessor) widget).veiled$tooltip();
        var timing = (net.methanium.veiled.mixin.client.presentation.WidgetTooltipTimingAccessor) holder;
        return timing.veiled$wasDisplayed()
            && net.minecraft.util.Util.getMillis() - timing.veiled$displayStartTime() > timing.veiled$delay().toMillis();
    }

    public static void selectorVisible(net.minecraft.client.gui.screens.Screen screen, Set<String> topics, boolean ability, boolean prompt,
            Set<java.util.UUID> limitedHandles,
            net.methanium.veiled.client.screen.widgets.UiRect bounds) {
        if (screen != net.minecraft.client.Minecraft.getInstance().gui.screen()
                || !net.methanium.veiled.client.screen.inventory.VeiledScreen.isActionSelector(screen)
                || OnboardingMatchContext.match == null || OnboardingMatchContext.ended) return;
        OnboardingExposure.actionExposureTick = OnboardingExposure.tickCount;
        OnboardingExposure.visibleActionTopics = Set.copyOf(topics);
        OnboardingExposure.visibleAbilityControl = ability;
        OnboardingExposure.visiblePromptControl = prompt;
        OnboardingExposure.visibleLimitedHandles = Set.copyOf(limitedHandles);
        OnboardingExposure.visibleTargetTopic = null;
        OnboardingAnchors.actionScreen = screen;
        OnboardingAnchors.actionBounds = bounds;
        OnboardingAnchors.actionAnchorTick = OnboardingExposure.tickCount;
    }
}
