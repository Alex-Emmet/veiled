package net.methanium.veiled.server.hosting;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;

public final class HostingAdapterGameTests {
    @GameTest public void pinnedLoginAdaptersTransformTheirActualMinecraftClasses(GameTestHelper helper) throws Exception {
        Class<?> listener=Class.forName("net.minecraft.server.network.ServerLoginPacketListenerImpl");
        Class.forName("net.minecraft.server.network.ServerLoginPacketListenerImpl$1");
        helper.assertTrue(net.methanium.veiled.mixin.hosting.HostingLoginAccess.class.isAssignableFrom(listener),"Login access adapter was not applied");
        helper.assertTrue(net.methanium.veiled.mixin.hosting.HostingCommonConnectionAccess.class.isAssignableFrom(
            Class.forName("net.minecraft.server.network.ServerCommonPacketListenerImpl")),"Configuration connection adapter was not applied");
        helper.succeed();
    }
}
