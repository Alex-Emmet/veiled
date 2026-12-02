package net.methanium.veiled.infrastructure.world.preparation;

final class BundleDisposalProgress implements AutoCloseable {
    private final CloseProgress acoustic;
    private final CloseProgress navigation;
    private final CloseProgress cartography;
    private final CloseProgress pin;
    private boolean running;

    BundleDisposalProgress(AutoCloseable acoustic, AutoCloseable navigation, AutoCloseable cartography, Runnable pin) {
        this.acoustic = new CloseProgress(acoustic);
        this.navigation = new CloseProgress(navigation);
        this.cartography = new CloseProgress(cartography);
        this.pin = new CloseProgress(pin == null ? null : pin::run);
    }

    @Override public void close() throws Exception {
        synchronized (this) {
            if (running) throw new IllegalStateException("Bundle disposal already running");
            running = true;
        }
        try {
            attempt();
        } finally {
            synchronized (this) { running = false; }
        }
    }

    private void attempt() throws Exception {
        Exception failure = null;
        for (var reader : new CloseProgress[] { acoustic, navigation, cartography }) {
            try {
                reader.attempt();
            } catch (Exception problem) {
                if (failure == null) failure = problem;
                else if (failure != problem) failure.addSuppressed(problem);
            }
        }
        if (failure != null) throw failure;
        pin.attempt();
    }

    private static final class CloseProgress {
        private final AutoCloseable resource;
        private boolean complete;

        CloseProgress(AutoCloseable resource) {
            this.resource = resource;
            complete = resource == null;
        }

        void attempt() throws Exception {
            if (complete) return;
            resource.close();
            complete = true;
        }
    }
}
