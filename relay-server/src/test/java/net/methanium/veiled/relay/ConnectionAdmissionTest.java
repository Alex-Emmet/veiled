package net.methanium.veiled.relay;

import net.methanium.veiled.hosting.protocol.admission.TicketPurpose;
import net.methanium.veiled.hosting.protocol.session.PeerId;

import org.junit.jupiter.api.Test;
import java.net.*;
import java.time.Duration;
import java.util.UUID;
import net.methanium.veiled.hosting.protocol.*;
import static org.junit.jupiter.api.Assertions.*;

class ConnectionAdmissionTest {
    @Test void poolsAndSourceQuotasRemainIndependentAndCloseIsIdempotent() throws Exception {
        var admission=new ConnectionAdmission(1,1,2,1,10);
        var source=InetAddress.getByName("127.0.0.1"); var other=InetAddress.getByName("127.0.0.2");
        var first=admission.acquire(source,false,0); assertNotNull(first);
        assertNull(admission.acquire(source,false,0));
        var data=admission.acquire(source,true,0); assertNotNull(data);
        var second=admission.acquire(other,false,0); assertNotNull(second);
        assertTrue(first.promoteHost(1));
        var reservation=second.promoteGuest(new PeerId(UUID.randomUUID()),1); assertNotNull(reservation);
        assertTrue(data.attach(reservation,TicketPurpose.GUEST_GAME_ATTACH,1));
        var hostData=admission.acquire(other,true,1); assertNotNull(hostData); assertTrue(hostData.attach(reservation,TicketPurpose.HOST_GAME_ATTACH,1));
        assertArrayEquals(new long[]{0,0,1,1,2},admission.counts());
        data.close(); data.close(); hostData.close(); reservation.close(); reservation.close(); second.close(); first.close(); first.close();
        assertArrayEquals(new long[]{0,0,0,0,0},admission.counts());
    }
    @Test void expiryWinsPromotionAndRetainsPendingCapacityUntilSocketCleanup() throws Exception {
        var admission=new ConnectionAdmission(1,1,1,1,10); var source=InetAddress.getLoopbackAddress();
        var expired=admission.acquire(source,false,0); assertTrue(expired.expire(10)); assertFalse(expired.promoteHost(10));
        assertNull(admission.acquire(source,false,11)); assertNotNull(admission.acquire(source,true,11));
        expired.close(); assertNotNull(admission.acquire(source,false,12));
    }
    @Test void heartbeatBudgetAllowsCadenceButNotFloods() {
        var bucket=new TokenBucket(4,24,Duration.ofMinutes(1),0);
        for(int second=0;second<120;second+=5) assertTrue(bucket.take(1,Duration.ofSeconds(second).toNanos()));
        for(int index=0;index<4;index++) bucket.take(1,Duration.ofSeconds(120).toNanos());
        assertFalse(bucket.take(1,Duration.ofSeconds(120).toNanos()));
    }
}
