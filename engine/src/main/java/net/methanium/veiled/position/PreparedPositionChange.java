package net.methanium.veiled.position;

public interface PreparedPositionChange extends AutoCloseable {
    static PreparedPositionChange once(Runnable validate, Runnable replace, java.util.function.Consumer<Boolean> release) {
        return new PreparedPositionChange() {
            private boolean installed;
            private boolean closed;

            @Override public void requireCurrent() {
                if (closed || installed) throw new IllegalStateException("Position preparation is no longer current");
                validate.run();
            }

            @Override public void install() {
                if (closed || installed) throw new IllegalStateException("Position preparation is no longer current");
                installed = true;
                replace.run();
            }

            @Override public void close() {
                if (!closed) {
                    closed = true;
                    release.accept(installed);
                }
            }
        };
    }

    void requireCurrent();
    void install();
    @Override
    void close();
}
