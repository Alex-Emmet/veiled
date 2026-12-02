package net.methanium.veiled.client.screen.inventory;

import net.methanium.veiled.client.screen.*;

import java.util.List;
import net.methanium.veiled.client.screen.diagram.DiagramInteractionController;
import net.methanium.veiled.network.view.gameplay.participant.AbilityView;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

public final class ActionTestAccess {
    private ActionTestAccess() {}
    public record AbilityActionBarEntry(AbilityView ability) {}
    public enum ActionButtonOperation { USE, CONFIRM, PASS, CHARGE, CLEAR }
    public record TargetProgress(int selected, int maximum) {
        public Identifier sprite() { return new net.methanium.veiled.client.screen.inventory.TargetProgress(selected, maximum).sprite(); }
    }
    public record ActionButtonSpec(ActionButtonOperation operation, boolean enabled, TargetProgress progress) {}
    public record ActionButtonGroup(List<ActionButtonSpec> buttons) {
        public static ActionButtonGroup from(AbilityActionBarEntry entry, DiagramInteractionController controller, boolean active) {
            var actual = net.methanium.veiled.client.screen.inventory.ActionButtonGroup.from(
                new net.methanium.veiled.client.screen.inventory.AbilityActionBarEntry(entry.ability()), controller, active);
            return new ActionButtonGroup(actual.buttons().stream().map(button -> new ActionButtonSpec(
                ActionButtonOperation.valueOf(button.operation().name()), button.enabled(),
                button.progress() == null ? null : new TargetProgress(button.progress().selected(), button.progress().maximum()))).toList());
        }
    }
    public record Instruction(Component instruction, Component progress) {}
    public static Instruction instruction(Component title, DiagramInteractionController controller) {
        var model = ActionInstructionText.from(title, controller);
        return new Instruction(model.instruction(), model.progress());
    }
    public static List<Component> stateLabels() {
        return java.util.Arrays.stream(ActionBarVisualState.values()).map(ActionStateText::label).toList();
    }
}
