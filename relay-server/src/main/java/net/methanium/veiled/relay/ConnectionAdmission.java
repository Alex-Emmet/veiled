package net.methanium.veiled.relay;

import net.methanium.veiled.hosting.protocol.admission.TicketPurpose;
import net.methanium.veiled.hosting.protocol.session.PeerId;

import java.net.InetAddress;
import java.util.*;
import net.methanium.veiled.hosting.protocol.*;

/** Lock order is relay ownership, then admission. No callbacks run under the admission monitor. */
final class ConnectionAdmission {
    private enum State { PENDING, EXPIRING, HOST, GUEST, DATA, CLOSED }
    private final int maximumHosts, maximumPeers, pendingMaximum, sourceMaximum;
    private final long pendingNanos;
    private final int[] pending = new int[2];
    private final Map<InetAddress,int[]> sources = new HashMap<>();
    private final Map<PeerId,Reservation> peers = new HashMap<>();
    private int hosts;
    ConnectionAdmission(int maximumHosts, int maximumPeers, int pendingMaximum, int sourceMaximum, long pendingNanos) {
        if (Math.min(Math.min(maximumHosts,maximumPeers),Math.min(pendingMaximum,sourceMaximum)) <= 0 || pendingNanos <= 0) throw new IllegalArgumentException();
        this.maximumHosts=maximumHosts; this.maximumPeers=maximumPeers; this.pendingMaximum=pendingMaximum; this.sourceMaximum=sourceMaximum; this.pendingNanos=pendingNanos;
    }
    synchronized Permit acquire(InetAddress source, boolean data, long now) {
        int pool=data?1:0;
        var counts=sources.get(source);
        if (pending[pool]>=pendingMaximum || counts!=null && counts[pool]>=sourceMaximum) return null;
        counts=sources.computeIfAbsent(source,ignored -> new int[2]); counts[pool]++; pending[pool]++;
        return new Permit(source,pool,now);
    }
    final class Permit implements AutoCloseable {
        private final InetAddress source;
        private final int pool;
        private final long accepted;
        private State state=State.PENDING;
        Permit(InetAddress source,int pool,long accepted) { this.source=source; this.pool=pool; this.accepted=accepted; }
        private boolean promotable(long now) {
            if (state!=State.PENDING) return false;
            if (now-accepted>=pendingNanos) { state=State.EXPIRING; return false; }
            return true;
        }
        private void releasePending() {
            var counts=sources.get(source); counts[pool]--; pending[pool]--;
            if (counts[0]==0 && counts[1]==0) sources.remove(source);
        }
        boolean promoteHost(long now) {
            synchronized(ConnectionAdmission.this) {
                if (pool!=0 || !promotable(now) || hosts>=maximumHosts) return false;
                releasePending(); state=State.HOST; hosts++; return true;
            }
        }
        Reservation promoteGuest(PeerId peer,long now) {
            synchronized(ConnectionAdmission.this) {
                if (pool!=0 || !promotable(now) || peers.size()>=maximumPeers || peers.containsKey(peer)) return null;
                var reservation=new Reservation(peer); peers.put(peer,reservation); releasePending(); state=State.GUEST; return reservation;
            }
        }
        boolean attach(Reservation reservation,TicketPurpose purpose,long now) {
            synchronized(ConnectionAdmission.this) {
                int leg=purpose==TicketPurpose.GUEST_GAME_ATTACH?0:1;
                if (pool!=1 || !promotable(now) || peers.get(reservation.peer)!=reservation || reservation.legs[leg]) return false;
                reservation.legs[leg]=true; releasePending(); state=State.DATA; return true;
            }
        }
        boolean expire(long now) {
            synchronized(ConnectionAdmission.this) {
                if (state==State.PENDING && now-accepted>=pendingNanos) { state=State.EXPIRING; return true; }
                return state==State.EXPIRING;
            }
        }
        @Override public void close() {
            synchronized(ConnectionAdmission.this) {
                if (state==State.PENDING || state==State.EXPIRING) releasePending();
                if (state==State.HOST) hosts--;
                state=State.CLOSED;
            }
        }
    }
    final class Reservation implements AutoCloseable {
        private final PeerId peer;
        private final boolean[] legs=new boolean[2];
        Reservation(PeerId peer) { this.peer=peer; }
        @Override public void close() { synchronized(ConnectionAdmission.this) { peers.remove(peer,this); } }
    }
    synchronized long[] counts() {
        return new long[]{pending[0], pending[1], hosts, peers.size(), 2L * peers.size()};
    }
}
