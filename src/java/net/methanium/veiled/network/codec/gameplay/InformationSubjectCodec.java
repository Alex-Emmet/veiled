package net.methanium.veiled.network.codec.gameplay;

import net.methanium.veiled.game.knowledge.information.value.*;

import net.methanium.veiled.network.*;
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


import java.util.ArrayList;
import net.methanium.veiled.game.knowledge.information.value.InformationSubject;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;

public final class InformationSubjectCodec {
    private InformationSubjectCodec() {}

    public static final StreamCodec<RegistryFriendlyByteBuf, InformationSubject> CODEC = StreamCodec.of(
        (buffer, subject) -> {
            switch (subject) {
                case InformationSubject.None ignored -> buffer.writeVarInt(0);
                case InformationSubject.Player single -> {
                    buffer.writeVarInt(1);
                    buffer.writeUUID(single.player());
                }
                case InformationSubject.Players multiple -> {
                    buffer.writeVarInt(2);
                    buffer.writeVarInt(multiple.players().size());
                    multiple.players().forEach(buffer::writeUUID);
                }
            }
        }, buffer -> switch (buffer.readVarInt()) {
            case 0 -> new InformationSubject.None();
            case 1 -> new InformationSubject.Player(buffer.readUUID());
            case 2 -> {
                int count = buffer.readVarInt();
                if (count < 2 || count > 4096) throw new IllegalArgumentException("Invalid subject size: " + count);
                var players = new ArrayList<java.util.UUID>(count);
                for (int index = 0; index < count; index++) players.add(buffer.readUUID());
                yield new InformationSubject.Players(players);
            }
            default -> throw new IllegalArgumentException("Invalid information subject kind");
        });
}
