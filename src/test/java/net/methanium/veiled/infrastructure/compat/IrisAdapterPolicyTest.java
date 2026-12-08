package net.methanium.veiled.infrastructure.compat;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Optional;
import org.junit.jupiter.api.Test;

class IrisAdapterPolicyTest {
    @Test
    void skipsTheAdapterWhenIrisIsAbsent() {
        assertEquals(IrisAdapterPolicy.Selection.ABSENT, IrisAdapterPolicy.select(Optional.empty()));
    }

    @Test
    void selectsThePinnedFriendlyVersion() {
        assertEquals(IrisAdapterPolicy.Selection.PINNED,
            IrisAdapterPolicy.select(Optional.of(IrisAdapterPolicy.SUPPORTED_FRIENDLY_VERSION)));
    }

    @Test
    void rejectsOtherBuildsAndTheMavenVersion() {
        assertEquals(IrisAdapterPolicy.Selection.UNSUPPORTED, IrisAdapterPolicy.select(Optional.of("1.11.8+mc26.3")));
        assertEquals(IrisAdapterPolicy.Selection.UNSUPPORTED, IrisAdapterPolicy.select(Optional.of("1.11.7+26.3-fabric")));
    }
}
