package net.methanium.veiled.map.packageio;

import java.io.IOException;
import java.nio.channels.*;
import java.nio.file.*;
import java.util.*;

final class PackageSourceLocks {
    private static final Map<Path,Pin> PINS=new HashMap<>();
    private static final class Pin {
        final FileChannel channel;
        final FileLock lock;
        int users=1;
        Pin(FileChannel channel,FileLock lock) { this.channel=channel; this.lock=lock; }
    }
    private PackageSourceLocks() {}
    static synchronized java.io.Closeable acquire(Path file) throws IOException {
        Path key=file.toAbsolutePath().normalize(); Pin pin=PINS.get(key);
        if (pin!=null) pin.users++;
        else {
            Files.createDirectories(key.getParent()); var channel=FileChannel.open(key,StandardOpenOption.CREATE,StandardOpenOption.READ,StandardOpenOption.WRITE);
            try {
                var lock=channel.tryLock(0,Long.MAX_VALUE,true);
                if (lock==null) throw new IOException("Package is being removed");
                pin=new Pin(channel,lock); PINS.put(key,pin);
            } catch (IOException | RuntimeException failure) { channel.close(); throw failure; }
        }
        Pin retained=pin;
        return new java.io.Closeable() {
            boolean closed;
            @Override public void close() throws IOException {
                synchronized (PackageSourceLocks.class) {
                    if (closed) return; closed=true;
                    if (--retained.users==0) { PINS.remove(key,retained); try { retained.lock.release(); } finally { retained.channel.close(); } }
                }
            }
        };
    }
    static FileChannel exclusive(Path file) throws IOException {
        Files.createDirectories(file.getParent()); FileChannel channel=FileChannel.open(file,StandardOpenOption.CREATE,StandardOpenOption.READ,StandardOpenOption.WRITE);
        try {
            if (channel.tryLock()==null) throw new IOException("Package has active source leases");
            return channel;
        } catch (OverlappingFileLockException busy) { channel.close(); throw new IOException("Package has active source leases",busy); }
        catch (IOException | RuntimeException failure) { channel.close(); throw failure; }
    }
}
