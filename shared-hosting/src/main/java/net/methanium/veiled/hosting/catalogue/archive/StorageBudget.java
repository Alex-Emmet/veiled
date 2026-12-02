package net.methanium.veiled.hosting.catalogue.archive;

import java.io.IOException;

public final class StorageBudget {
    // Keep room for receipts, journals and concurrent game/config writes, not just content bytes.
    public static final long RESERVE_BYTES=64L*1024*1024;
    private StorageBudget(){}
    public static long requiredBeforeDownload(long archive,long expansion,long reserve){
        if(archive<0 || expansion<=0 || reserve<0)throw new IllegalArgumentException("Unknown or negative storage budget");
        return Math.addExact(Math.addExact(archive,expansion),reserve);
    }
    public static void require(long available,long needed) throws InsufficientStorageException {
        if(available<needed)throw new InsufficientStorageException();
    }
    public static final class InsufficientStorageException extends IOException {
        public InsufficientStorageException(){super("Insufficient storage for the complete operation");}
    }
}
