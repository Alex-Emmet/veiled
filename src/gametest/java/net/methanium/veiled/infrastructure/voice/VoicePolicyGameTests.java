package net.methanium.veiled.infrastructure.voice;

import java.util.UUID;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.methanium.veiled.server.ServerRuntime;
import net.minecraft.gametest.framework.GameTestHelper;

public final class VoicePolicyGameTests {
    @GameTest
    public void matchPresentationCleanupKeepsAdministrativePolicy(GameTestHelper helper) {
        var voice = ServerRuntime.get(helper.getLevel().getServer()).voice();
        UUID defender = UUID.randomUUID(), other = UUID.randomUUID();
        try {
            voice.setMuted(defender, true);
            voice.setAdministrativeGain(defender, 0.5D);
            voice.setAdministrativeGain(other, 3.0D);
            voice.setDefendingSpeaker(defender, 4.0D);
            helper.assertTrue(voice.defending(defender), "Nominee must be the defending speaker");
            helper.assertTrue(voice.effectiveGain(defender) == 2.0D, "Defender and administrative gains must multiply");
            helper.assertTrue(voice.effectiveGain(other) == 3.0D, "Other speakers retain only administrative gain");

            voice.clearDefendingSpeaker();
            VeiledVoiceRouting.clear();
            helper.assertTrue(!voice.defending(defender), "Match cleanup must remove the defender");
            helper.assertTrue(voice.effectiveGain(defender) == 0.5D, "Match cleanup must retain administrative gain");
            helper.assertTrue(voice.muted(defender) && VoiceModerationBridge.snapshot().muted(defender),
                "Match cleanup must retain the authoritative mute and its packet-thread snapshot");
            voice.resetAdministrativeGain(defender);
            helper.assertTrue(voice.effectiveGain(defender) == 1.0D, "Reset restores unity gain");
        } finally {
            voice.clearDefendingSpeaker();
            voice.setMuted(defender, false);
            voice.resetAdministrativeGain(defender);
            voice.resetAdministrativeGain(other);
        }
        helper.succeed();
    }
}
