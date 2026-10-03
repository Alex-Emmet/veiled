package net.methanium.veiled.debug;

import java.lang.management.BufferPoolMXBean;
import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.List;

public final class MemoryDiagnostics {
    private static final boolean ENABLED = Boolean.getBoolean("veiled.debug.memory");

    private MemoryDiagnostics() {}

    public static boolean enabled() { return ENABLED; }

    public static List<String> jvmLines() {
        List<String> lines = new ArrayList<>();
        var bean = ManagementFactory.getMemoryMXBean();
        var heap = bean.getHeapMemoryUsage();
        var nonHeap = bean.getNonHeapMemoryUsage();
        lines.add("heap used=" + bytes(heap.getUsed()) + ", committed=" + bytes(heap.getCommitted())
            + ", max=" + bytes(heap.getMax()));
        lines.add("non-heap used=" + bytes(nonHeap.getUsed()) + ", committed=" + bytes(nonHeap.getCommitted()));
        for (BufferPoolMXBean pool : ManagementFactory.getPlatformMXBeans(BufferPoolMXBean.class)) {
            lines.add("buffer " + pool.getName() + " count=" + pool.getCount() + ", used="
                + bytes(pool.getMemoryUsed()) + ", capacity=" + bytes(pool.getTotalCapacity()));
        }
        return List.copyOf(lines);
    }

    public static void logJvm(String reason) {
        if (!ENABLED) return;
        for (String line : jvmLines()) {
            net.methanium.veiled.Veiled.LOGGER.info("[MEM] {} {}", reason, line);
        }
    }

    private static String bytes(long value) {
        return value < 0 ? "n/a" : "%.1f MiB".formatted(value / (1024.0 * 1024.0));
    }
}
