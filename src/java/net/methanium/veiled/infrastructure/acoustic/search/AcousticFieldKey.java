package net.methanium.veiled.infrastructure.acoustic.search;

import java.util.Objects;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticMedium;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticMode;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticListeningProfile;

public record AcousticFieldKey(int sourceIndex, AcousticMedium medium, AcousticMode mode,
        AcousticListeningProfile profile, long geometryGeneration, long portalRevision, int maxCost) {
    public AcousticFieldKey {
        Objects.requireNonNull(medium);
        Objects.requireNonNull(mode);
        Objects.requireNonNull(profile);
        if (maxCost < 0 || maxCost > 256) throw new IllegalArgumentException("Invalid acoustic search budget");
    }
    public AcousticFieldKey(int sourceIndex, AcousticMedium medium, AcousticMode mode,
            AcousticListeningProfile profile, long geometryGeneration, long portalRevision) {
        this(sourceIndex, medium, mode, profile, geometryGeneration, portalRevision, profile.maxCost());
    }
    public AcousticFieldKey(int sourceIndex, AcousticMedium medium, AcousticMode mode, long geometryGeneration, long portalRevision) {
        this(sourceIndex, medium, mode, AcousticListeningProfile.PARTICIPANT, geometryGeneration, portalRevision);
    }
}
