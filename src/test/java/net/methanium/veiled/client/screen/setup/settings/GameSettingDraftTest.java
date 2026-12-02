package net.methanium.veiled.client.screen.setup.settings;

import static org.junit.jupiter.api.Assertions.*;
import java.util.List;
import org.junit.jupiter.api.Test;
import net.methanium.veiled.network.payload.setup.settings.ApplyGameSettingOverridesPayload;
import net.methanium.veiled.network.view.setup.settings.GameSettingEntryView;

class GameSettingDraftTest {
    @Test void sharedDurationValidationPreservesTickAndUnitSemantics() {
        var definition = net.methanium.veiled.config.settings.GameSettingCatalog.require("freeDayTicks");
        for (String raw : List.of("30s", "2m", "1m30s", "600t", "600"))
            assertTrue(GameSettingWidgetFactory.validInput(definition, raw), raw);
        assertEquals(definition.parse("600t"), definition.parse("600"));
        assertEquals(definition.parse("90s"), definition.parse("1m30s"));
        assertFalse(GameSettingWidgetFactory.validInput(definition, "not a duration"));
    }

    private final GameSettingEntryView entry = new GameSettingEntryView("freeDayTicks", "390s (7800 ticks)",
        "420s (8400 ticks)", "420s (8400 ticks)", "TICKS", "7m", "390s");

    @Test void resetUsesServerProjectedDefaultInputAndQueuesAnExplicitClear() {
        var draft = new GameSettingDraft();
        draft.edit(entry.id(), "8m");
        draft.reset(entry.id());
        assertEquals("390s", draft.value(entry));
        assertEquals(List.of(new ApplyGameSettingOverridesPayload.Change(entry.id(), true, "")), draft.changes());
        draft.acknowledge(draft.submittedSequences());
        assertTrue(draft.empty());
    }

    @Test void acknowledgmentRetainsEditsMadeAfterSubmission() {
        var draft = new GameSettingDraft();
        draft.edit(entry.id(), "8m");
        var submitted = draft.submittedSequences();
        draft.edit(entry.id(), "9m");
        draft.acknowledge(submitted);
        assertEquals("9m", draft.value(entry));
        assertFalse(draft.empty());
        draft.acknowledge(draft.submittedSequences());
        assertTrue(draft.empty());
    }

    @Test void editingAfterResetReplacesClearAndRejectsMalformedInputLocally() {
        var draft = new GameSettingDraft();
        draft.reset(entry.id());
        draft.edit(entry.id(), "bad duration");
        assertFalse(draft.valid());
        draft.edit(entry.id(), "8m");
        assertTrue(draft.valid());
        assertEquals(List.of(new ApplyGameSettingOverridesPayload.Change(entry.id(), false, "8m")), draft.changes());
    }

    @Test void snapshotRestoresInvalidTextAndInvalidatesOldAcknowledgments() {
        var draft = new GameSettingDraft();
        draft.edit(entry.id(), "bad duration");
        var submitted = draft.submittedSequences();
        var snapshot = draft.snapshot();
        draft.clear();
        draft.restore(snapshot);
        draft.acknowledge(submitted);
        assertEquals("bad duration", draft.value(entry));
        assertFalse(draft.valid());
    }

    @Test void matchingAuthoritativeValuesDoNotAcknowledgeAnOperation() {
        var draft = new GameSettingDraft();
        draft.edit(entry.id(), "6m30s");
        var matching = new GameSettingEntryView(entry.id(), entry.mapDefault(), entry.mapDefault(),
            entry.mapDefault(), "TICKS", "390s", "390s");
        assertEquals("6m30s", draft.value(matching));
        assertFalse(draft.empty());
    }
}
