package net.methanium.veiled.map.persistence;

import java.io.IOException;
import java.util.List;
import net.methanium.veiled.map.persistence.PathSourceRepository.Allowance;
import net.methanium.veiled.map.persistence.PathSourceRepository.Page;
import net.methanium.veiled.map.persistence.PathSourceRepository.Revision;

public final class PathSourceScan<T> {
    @FunctionalInterface
    public interface Read<T> {
        Page<T> page(long after, Allowance allowance);
    }

    @FunctionalInterface
    public interface Row<T> {
        void accept(T value) throws IOException;
    }

    public static final class InvalidPage extends IOException {
        private InvalidPage(String reason) {
            super(reason);
        }
    }

    private final Revision revision;
    private final Read<T> read;
    private final Allowance allowance;
    private long after = -1;
    private boolean exhausted;

    public PathSourceScan(Revision revision, Read<T> read, Allowance allowance) {
        this.revision = revision;
        this.read = read;
        this.allowance = allowance;
    }

    public boolean exhausted() {
        return exhausted;
    }

    public List<T> nextPage() throws IOException {
        if (exhausted) return List.of();

        var page = checkedPage(revision, after, allowance, read.page(after, allowance));
        after = page.scannedThrough();
        exhausted = page.exhausted();
        return page.values();
    }

    public void visitRows(Runnable checkpoint, Row<T> visitor) throws IOException {
        while (!exhausted) {
            checkpoint.run();
            for (var value : nextPage()) visitor.accept(value);
        }
    }

    public static <T> Page<T> checkedPage(Revision revision, long after, Allowance allowance, Page<T> page)
            throws InvalidPage {
        if (!revision.equals(page.revision())) {
            throw new InvalidPage("Source revision changed during scan");
        }
        long through = page.scannedThrough();
        int values = page.values().size();
        if (through < after || !page.exhausted() && through == after
                || values > 0 && through - (values - 1L) <= after) {
            throw new InvalidPage("Invalid source scan continuation");
        }
        if (values > allowance.rows() || values > allowance.work()) {
            throw new InvalidPage("Source page exceeded the admitted row or work limit");
        }

        return page;
    }
}
