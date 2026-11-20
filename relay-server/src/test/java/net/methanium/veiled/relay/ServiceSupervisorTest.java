package net.methanium.veiled.relay;

import org.junit.jupiter.api.Test;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

class ServiceSupervisorTest {
    static final class Service implements ManagedService {
        final CompletableFuture<Void> stopped=new CompletableFuture<>(); boolean closed;
        public CompletionStage<Void> termination(){return stopped;}
        public boolean ready(){return !closed && !stopped.isDone();}
        public void close(){closed=true;stopped.complete(null);}
    }
    @Test void mandatoryTerminationFailsTheSupervisorAndClosesEveryOwner() {
        var first=new Service(); var second=new Service();
        try(var supervisor=new ServiceSupervisor()) {
            supervisor.watch(ServiceSupervisor.Service.CATALOGUE,first); supervisor.watch(ServiceSupervisor.Service.TRANSPORT,second);
            assertTrue(supervisor.ready()); second.stopped.completeExceptionally(new IllegalStateException("listener failed"));
            assertFalse(supervisor.ready()); assertThrows(CompletionException.class,supervisor::await);
        }
        assertTrue(first.closed); assertTrue(second.closed);
    }
    @Test void intentionalShutdownDoesNotBecomeAServiceFailure() {
        var service=new Service(); var supervisor=new ServiceSupervisor(); supervisor.watch(ServiceSupervisor.Service.TRANSPORT,service); supervisor.close(); supervisor.await(); supervisor.close(); assertTrue(service.closed);
    }
}
