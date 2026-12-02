package net.methanium.veiled.server.chat;

import static org.junit.jupiter.api.Assertions.*;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import net.methanium.veiled.server.chat.ChatAudiencePolicy.Kind;
import net.methanium.veiled.server.chat.ChatAudiencePolicy.Member;

final class ChatAudiencePolicyTest {
    @Test void observerTextUsesMembershipInsteadOfSpatialEligibility() {
        UUID match = UUID.randomUUID();
        var observer = member(match, Kind.OBSERVER, true);
        var admin = member(match, Kind.ADMIN_OBSERVER, true);
        var participant = member(match, Kind.PARTICIPANT, true);
        assertTrue(ChatAudiencePolicy.mayDeliver(observer, admin, false, false));
        assertFalse(ChatAudiencePolicy.mayDeliver(observer, participant, false, true));
        assertTrue(ChatAudiencePolicy.mayDeliver(observer, participant, true, false));
    }

    @Test void inactiveAndDifferentMatchObserversAreExcluded() {
        UUID match = UUID.randomUUID();
        var source = member(match, Kind.OBSERVER, true);
        assertFalse(ChatAudiencePolicy.mayDeliver(source, member(match, Kind.OBSERVER, false), false, true));
        assertFalse(ChatAudiencePolicy.mayDeliver(source,
            member(UUID.randomUUID(), Kind.ADMIN_OBSERVER, true), false, true));
    }

    @Test void publicAndSelfDeliveryPreserveVanillaAudience() {
        var source = member(null, Kind.OTHER, false);
        assertTrue(ChatAudiencePolicy.mayDeliver(source, source, false, false));
        assertTrue(ChatAudiencePolicy.mayDeliver(source, member(null, Kind.OTHER, false), true, false));
        assertFalse(ChatAudiencePolicy.mayDeliver(source, member(null, Kind.OTHER, false), false, true));
    }

    private static Member member(UUID match, Kind kind, boolean active) {
        return new Member(UUID.randomUUID(), match, kind, active);
    }
}
