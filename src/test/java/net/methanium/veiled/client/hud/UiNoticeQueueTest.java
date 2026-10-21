package net.methanium.veiled.client.hud;

import static org.junit.jupiter.api.Assertions.*;
import net.methanium.veiled.network.notice.UiNoticePriority;
import org.junit.jupiter.api.Test;

class UiNoticeQueueTest {
    private static UiNotice<String> notice(String key, String group, UiNoticePriority priority, long ticks) {
        return new UiNotice<>(key, group, key, priority, ticks);
    }

    @Test void lifeEventPreemptsAndResumesPhaseWithRemainingTime() {
        var queue = new UiNoticeQueue<String>();
        queue.offer(notice("night", "phase", UiNoticePriority.PHASE, 40));
        queue.tick();
        queue.offer(notice("death", "life", UiNoticePriority.LIFE_EVENT, 60));
        queue.offer(notice("hint", "hint", UiNoticePriority.INFORMATION, 5));
        assertEquals("death", queue.current());
        for (int i = 0; i < 60; i++) queue.tick();
        assertEquals("night", queue.current());
        for (int i = 0; i < 39; i++) queue.tick();
        assertEquals("hint", queue.current());
    }

    @Test void obsoletePhaseAndResolvedDecisionNeverResume() {
        var queue = new UiNoticeQueue<String>();
        queue.offer(notice("return-home", "phase", UiNoticePriority.PHASE, 40));
        queue.offer(notice("death", "life", UiNoticePriority.LIFE_EVENT, 2));
        queue.offer(notice("choice", "decision", UiNoticePriority.REQUIRED_CHOICE, 40));
        queue.invalidateGroup("phase");
        queue.invalidateGroup("decision");
        queue.offer(notice("night", "phase", UiNoticePriority.PHASE, 40));
        queue.tick(); queue.tick();
        assertEquals("night", queue.current());
        assertEquals(0, queue.pendingCount());
    }

    @Test void equalPriorityIsFifoAndDuplicateKeysCoalesce() {
        var queue = new UiNoticeQueue<String>();
        queue.offer(notice("first", "life", UiNoticePriority.LIFE_EVENT, 1));
        queue.offer(notice("second", "life", UiNoticePriority.LIFE_EVENT, 1));
        queue.offer(notice("second", "life", UiNoticePriority.LIFE_EVENT, 1));
        queue.offer(notice("third", "life", UiNoticePriority.LIFE_EVENT, 1));
        assertEquals(2, queue.pendingCount());
        queue.tick(); assertEquals("second", queue.current());
        queue.tick(); assertEquals("third", queue.current());
        queue.tick(); assertNull(queue.current());
    }

    @Test void overflowEvictsInformationAndProtectsCriticalEvents() {
        var queue = new UiNoticeQueue<String>(2);
        queue.offer(notice("error", "error", UiNoticePriority.ERROR, 1));
        for (int i = 0; i < 10; i++) queue.offer(notice("hint" + i, "hint", UiNoticePriority.INFORMATION, 1));
        assertEquals(2, queue.pendingCount());
        for (int i = 0; i < 5; i++) queue.offer(notice("death" + i, "life", UiNoticePriority.LIFE_EVENT, 1));
        assertEquals(5, queue.pendingCount());
        for (int i = 0; i < 5; i++) { queue.tick(); assertEquals("death" + i, queue.current()); }
        queue.clear();
        assertNull(queue.current());
        assertEquals(0, queue.pendingCount());
    }

    @Test void invalidatingActiveNoticeImmediatelyAdvances() {
        var queue = new UiNoticeQueue<String>();
        queue.offer(notice("choice", "decision", UiNoticePriority.REQUIRED_CHOICE, 20));
        queue.offer(notice("phase", "phase", UiNoticePriority.PHASE, 20));
        queue.invalidateGroup("decision");
        assertEquals("phase", queue.current());
        assertThrows(IllegalArgumentException.class, () -> notice("bad", "hint", UiNoticePriority.INFORMATION, 0));
    }
}
