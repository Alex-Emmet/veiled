package net.methanium.veiled.infrastructure.world.preparation;

import java.io.IOException;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;

public interface ChunkPlanReader extends AutoCloseable {
    ChunkPlanPage next(int candidateBudget, int resultBudget, IoCancellation cancellation) throws IOException;
    @Override void close() throws IOException;
}
