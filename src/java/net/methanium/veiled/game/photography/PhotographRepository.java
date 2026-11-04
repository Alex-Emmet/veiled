package net.methanium.veiled.game.photography;

import java.io.IOException;
import java.util.UUID;

public interface PhotographRepository {
    record StoredPhoto(String contentHash, int compressedBytes) {}

    StoredPhoto persist(UUID photoId, byte[] submitted, FilmState.Type filmType) throws IOException;
    byte[] read(UUID photoId) throws IOException;
    void deleteAll() throws IOException;
}
