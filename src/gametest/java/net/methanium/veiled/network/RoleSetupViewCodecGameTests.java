package net.methanium.veiled.network;

import java.util.List;

import io.netty.buffer.Unpooled;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.methanium.veiled.network.view.RolePublicView;
import net.methanium.veiled.network.view.RoleSetupArchetypeView;
import net.methanium.veiled.network.view.RoleSetupAvailability;
import net.methanium.veiled.network.view.RoleSetupEntryView;
import net.methanium.veiled.network.view.RoleSetupIssueSeverity;
import net.methanium.veiled.network.view.RoleSetupIssueView;
import net.methanium.veiled.network.view.RoleSetupView;

public final class RoleSetupViewCodecGameTests {
    @GameTest
    public void roundTripsEveryRoleSetupField(GameTestHelper helper) {
        RolePublicView role = new RolePublicView("test", "role.test.name", "role.test.description",
            "GOOD", "VILLAGER", 2, 4, 3);
        RoleSetupView original = new RoleSetupView(42L, "auto_standard", 10,
            List.of(new RoleSetupArchetypeView("VILLAGER", 6, 11)),
            List.of(new RoleSetupEntryView(role, true, RoleSetupAvailability.AVAILABLE)),
            List.of(new RoleSetupIssueView(RoleSetupIssueSeverity.ERROR, "role_pool.test",
                "Example validation problem")));
        RegistryFriendlyByteBuf buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(),
            helper.getLevel().registryAccess());

        RoleSetupViewCodec.CODEC.encode(buffer, original);
        RoleSetupView decoded = RoleSetupViewCodec.CODEC.decode(buffer);

        if (!original.equals(decoded)) throw new AssertionError("Role setup view codec changed fields");
        helper.succeed();
    }
}
