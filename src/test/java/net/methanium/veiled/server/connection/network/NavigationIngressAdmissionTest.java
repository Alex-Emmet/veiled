package net.methanium.veiled.server.connection.network;

import static org.junit.jupiter.api.Assertions.*;

import net.methanium.veiled.network.payload.gameplay.spatial.NavigationGraphRequestPayload;
import net.methanium.veiled.server.connection.network.ParticipantNetworkRuntime.Traffic;
import org.junit.jupiter.api.Test;

class NavigationIngressAdmissionTest {
    @Test void navigationReadsDoNotSpendGameplayReadCredits() {
        assertNotEquals(Traffic.READ, Traffic.NAVIGATION);
        var read = new ParticipantIngressBudget(Traffic.READ.capacity, Traffic.READ.refill, 0);
        var navigation = new ParticipantIngressBudget(Traffic.NAVIGATION.capacity, Traffic.NAVIGATION.refill, 0);

        for (int i = 0; i < NavigationGraphRequestPayload.MAX_IN_FLIGHT + 1; i++) assertTrue(navigation.spend(0));
        assertTrue(read.spend(0), "A page burst must leave gameplay reads admitted");
    }

    @Test void navigationAdmissionStaysBounded() {
        var navigation = new ParticipantIngressBudget(Traffic.NAVIGATION.capacity, Traffic.NAVIGATION.refill, 0);
        int admitted = 0;
        for (int i = 0; i < 1000; i++) if (navigation.spend(0)) admitted++;
        assertEquals(NavigationGraphRequestPayload.ADMISSION_BURST, admitted);
        assertEquals(NavigationGraphRequestPayload.ADMISSION_BURST, Traffic.NAVIGATION.capacity);
        assertEquals(NavigationGraphRequestPayload.ADMISSION_REFILL, Traffic.NAVIGATION.refill);
    }

    // Client pacing is half the server budget, plus one preload request per tick, with two client ticks arriving together.
    @Test void pacedClientWithPreloadIsNeverRefused() {
        var navigation = new ParticipantIngressBudget(Traffic.NAVIGATION.capacity, Traffic.NAVIGATION.refill, 0);
        int firstTick = NavigationGraphRequestPayload.ADMISSION_BURST / 2, steady = NavigationGraphRequestPayload.ADMISSION_REFILL / 2;
        for (int clientTick = 0; clientTick < 400; clientTick += 2) {
            int serverTick = clientTick + 1;
            int arriving = (clientTick == 0 ? firstTick : steady) + steady + 2;
            for (int i = 0; i < arriving; i++) assertTrue(navigation.spend(serverTick), "server tick " + serverTick);
        }
    }
}
