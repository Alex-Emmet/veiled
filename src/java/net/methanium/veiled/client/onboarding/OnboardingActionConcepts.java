package net.methanium.veiled.client.onboarding;

import java.util.Set;
import net.methanium.veiled.game.knowledge.presentation.RuleConcept;
import net.methanium.veiled.network.view.gameplay.participant.AbilityView;

public final class OnboardingActionConcepts {
    private OnboardingActionConcepts() {}

    public static Set<String> visible(AbilityView ability, boolean selectorOpen) {
        return visible(ability.concepts(), selectorOpen);
    }

    private static Set<String> visible(Set<RuleConcept> concepts, boolean selectorOpen) {
        var topics = new java.util.HashSet<String>();
        if (concepts.contains(RuleConcept.SHARED_TARGET_AGREEMENT)) topics.add("ability.agreement");
        if (selectorOpen && concepts.contains(RuleConcept.ORDERED_TARGETS)) topics.add("target.ordered");
        return Set.copyOf(topics);
    }

    public static Set<String> visiblePrompt(net.methanium.veiled.network.view.gameplay.participant.PendingPromptView prompt) {
        return prompt.canAnswer() ? visible(prompt.concepts(), false) : Set.of();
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
        var runtime = ClientOnboarding.currentRuntime();
        if (runtime == null || screen != net.minecraft.client.Minecraft.getInstance().gui.screen()
                || !net.methanium.veiled.client.screen.inventory.VeiledScreen.isActionSelector(screen)
                || !runtime.exposures.currentParticipant()) return;
        var exposures = runtime.exposures;
        exposures.actionExposureTick = exposures.tickCount;
        exposures.visibleActionTopics = Set.copyOf(topics);
        exposures.visibleAbilityControl = ability;
        exposures.visiblePromptControl = prompt;
        exposures.visibleLimitedHandles = Set.copyOf(limitedHandles);
        exposures.visibleTargetTopic = null;
        runtime.anchors.put(OnboardingAnchors.Id.ACTIONS, screen, bounds);
    }
}
