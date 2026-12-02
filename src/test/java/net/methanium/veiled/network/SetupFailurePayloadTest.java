package net.methanium.veiled.network;

import net.methanium.veiled.network.codec.cartography.*;
import net.methanium.veiled.network.codec.common.*;
import net.methanium.veiled.network.codec.gameplay.*;
import net.methanium.veiled.network.codec.reference.*;
import net.methanium.veiled.network.codec.setup.*;
import net.methanium.veiled.network.payload.gameplay.action.*;
import net.methanium.veiled.network.payload.gameplay.feedback.*;
import net.methanium.veiled.network.payload.gameplay.meeting.*;
import net.methanium.veiled.network.payload.gameplay.shop.*;
import net.methanium.veiled.network.payload.gameplay.spatial.*;
import net.methanium.veiled.network.payload.setup.map.*;
import net.methanium.veiled.network.payload.setup.room.*;
import net.methanium.veiled.network.payload.setup.roster.*;
import net.methanium.veiled.network.payload.setup.settings.*;
import net.methanium.veiled.network.payload.setup.snapshot.*;
import net.methanium.veiled.network.projection.gameplay.*;
import net.methanium.veiled.network.projection.reference.*;
import net.methanium.veiled.network.receiver.documents.*;
import net.methanium.veiled.network.receiver.gameplay.*;
import net.methanium.veiled.network.receiver.inventory.*;
import net.methanium.veiled.network.receiver.mapeditor.*;
import net.methanium.veiled.network.receiver.photography.*;
import net.methanium.veiled.network.receiver.setup.*;
import net.methanium.veiled.network.receiver.spatial.*;


import io.netty.buffer.Unpooled;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SetupFailurePayloadTest {
    @Test void applyFailurePreservesTranslationArgumentsAcrossWire() {
        var buffer=new RegistryFriendlyByteBuf(Unpooled.buffer(),RegistryAccess.EMPTY);
        try {
            var result=new SetupApplyResultPayload(UUID.randomUUID(),UUID.randomUUID(),SetupApplyResultPayload.Status.INVALID,12,
                "validation.veiled.map.capacity",List.of("16","8"));
            SetupApplyResultPayload.CODEC.encode(buffer,result);
            var decoded=SetupApplyResultPayload.CODEC.decode(buffer);
            assertEquals(result,decoded);
            assertFalse(buffer.isReadable());
        } finally { buffer.release(); }
    }

    @Test void previewFailurePreservesTranslationArgumentsWithoutMapDerivedViews() {
        var buffer=new RegistryFriendlyByteBuf(Unpooled.buffer(),RegistryAccess.EMPTY);
        try {
            var result=new SetupPreviewProtocol.Result(UUID.randomUUID(),UUID.randomUUID(),4,6,null,null,null,null,List.of(),
                "error.veiled.setup.conflict",List.of("12"));
            SetupPreviewProtocol.Result.CODEC.encode(buffer,result);
            assertEquals(result,SetupPreviewProtocol.Result.CODEC.decode(buffer));
            assertFalse(buffer.isReadable());
        } finally { buffer.release(); }
    }

    @Test void decoderRejectsExcessiveArgumentCountBeforeReadingArguments() {
        var buffer=new RegistryFriendlyByteBuf(Unpooled.buffer(),RegistryAccess.EMPTY);
        try {
            buffer.writeUUID(UUID.randomUUID()); buffer.writeUUID(UUID.randomUUID());
            buffer.writeByte(2); buffer.writeVarLong(0); buffer.writeUtf("error.veiled.setup.conflict"); buffer.writeVarInt(Integer.MAX_VALUE);
            assertThrows(IllegalArgumentException.class,() -> SetupApplyResultPayload.CODEC.decode(buffer));
        } finally { buffer.release(); }
    }
}
