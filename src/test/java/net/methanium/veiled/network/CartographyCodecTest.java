package net.methanium.veiled.network;

import net.methanium.veiled.map.cartography.CartographyFixtures;

import net.methanium.veiled.map.cartography.model.*;
import net.methanium.veiled.map.cartography.raster.*;
import net.methanium.veiled.map.cartography.validation.*;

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


import static org.junit.jupiter.api.Assertions.*;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.stream.IntStream;
import java.util.*;
import io.netty.buffer.Unpooled;
import net.methanium.veiled.map.authoring.MapEditorAction;
import net.methanium.veiled.network.payload.cartography.*;
import net.methanium.veiled.network.payload.documents.*;
import net.methanium.veiled.network.payload.inventory.*;
import net.methanium.veiled.network.payload.match.*;
import net.methanium.veiled.network.payload.photography.*;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import org.junit.jupiter.api.Test;

class CartographyCodecTest {
    @Test void legacyPreviewRejectsUnrepresentableCartographyBeforeWriting() {
        var base = CartographyFixtures.page("base");
        var wider = new MapPage(base.id(), base.displayName(), CartographyLimits.HISTORICAL_PAGE_DIMENSION + 1,
            base.height(), base.projection(), base.drawing(), base.hotspots(), base.worldRegions());
        var many = IntStream.rangeClosed(0, CartographyLimits.PAGES).mapToObj(index -> CartographyFixtures.page("page_" + index)).toList();
        var wideBook = new CartographyDefinition(base.id(), false, CartographyDefinition.PageFallback.BASE_PAGE, List.of(wider));
        var manyPages = new CartographyDefinition("page_0", false, CartographyDefinition.PageFallback.BASE_PAGE, many);

        for (var unsupported : List.of(wideBook, manyPages)) {
            var bytes = new ByteArrayOutputStream();
            assertFalse(CartographyCodec.fitsLegacy(unsupported));
            assertThrows(IOException.class, () -> CartographyCodec.write(unsupported, bytes, 4096));
            assertEquals(0, bytes.size());
        }
    }

    @Test void familyCatalogueFieldsRoundTripWithoutChangingLegacyLocalEntries() {
        var buffer=new RegistryFriendlyByteBuf(Unpooled.buffer(),RegistryAccess.EMPTY);
        try {
            var family=new net.methanium.veiled.hosting.catalogue.release.MapFamilyKey(UUID.randomUUID(),"publisher","map");
            var entries=List.of(new net.methanium.veiled.network.view.cartography.CartographyCatalogueEntry("remote","map","Map",null,
                    true,true,true,false,family,"Release 2",2,true),
                new net.methanium.veiled.network.view.cartography.CartographyCatalogueEntry("local","map","Map",null,true,true,false,false));
            var catalogue = new PublishedCartographyProtocol.Catalogue(UUID.randomUUID(), UUID.randomUUID(), 4,
                PublishedCartographyProtocol.PageStatus.AVAILABLE, null, entries);
            PublishedCartographyProtocol.Catalogue.CODEC.encode(buffer,catalogue);
            assertEquals(catalogue,PublishedCartographyProtocol.Catalogue.CODEC.decode(buffer));
            var prepared = new PublishedCartographyProtocol.Catalogue(catalogue.epoch(), catalogue.requestId(), catalogue.revision(),
                catalogue.status(), catalogue.nextCursor(), entries, PublishedCartographyProtocol.EncodedRows.prepare(entries));
            PublishedCartographyProtocol.Catalogue.CODEC.encode(buffer, prepared);
            assertEquals(catalogue, PublishedCartographyProtocol.Catalogue.CODEC.decode(buffer));
            assertFalse(buffer.isReadable());
        } finally {buffer.release();}
    }
    @Test void emptyCataloguePageCarriesContinuationAndRequestIdentity() {
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
        try {
            var epoch = UUID.randomUUID();
            var id = UUID.randomUUID();
            String cursor = "r" + "a".repeat(64) + ".release";
            var request = new PublishedCartographyProtocol.CatalogueRequest(epoch, id, 4, cursor, "village", null);
            PublishedCartographyProtocol.CatalogueRequest.CODEC.encode(buffer, request);
            assertEquals(request, PublishedCartographyProtocol.CatalogueRequest.CODEC.decode(buffer));

            var page = new PublishedCartographyProtocol.Catalogue(epoch, id, 4,
                PublishedCartographyProtocol.PageStatus.AVAILABLE, cursor, List.of());
            PublishedCartographyProtocol.Catalogue.CODEC.encode(buffer, page);
            assertEquals(page, PublishedCartographyProtocol.Catalogue.CODEC.decode(buffer));
            assertFalse(buffer.isReadable());
            assertThrows(IllegalArgumentException.class, () -> new PublishedCartographyProtocol.CatalogueRequest(
                epoch, id, -1, cursor, "village", null));
        } finally {
            buffer.release();
        }
    }
    @Test void recoveryCarriesOperationIdentityAndServerOutcome() {
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
        try {
            var session = UUID.randomUUID(); var operation = UUID.randomUUID();
            for (boolean accepted : new boolean[] {false, true}) {
                var ack = new CartographyEditorAckPayload(session, operation, 4, 6, accepted);
                CartographyEditorAckPayload.CODEC.encode(buffer, ack);
                assertEquals(ack, CartographyEditorAckPayload.CODEC.decode(buffer));
                assertFalse(buffer.isReadable()); buffer.clear();
            }
            for (var request : List.of(new CartographyEditorSnapshotRequestPayload(session, 4),
                    new CartographyEditorSnapshotRequestPayload(session, 4, operation))) {
                CartographyEditorSnapshotRequestPayload.CODEC.encode(buffer, request);
                assertEquals(request, CartographyEditorSnapshotRequestPayload.CODEC.decode(buffer));
                assertFalse(buffer.isReadable()); buffer.clear();
            }
        } finally { buffer.release(); }
    }
    @Test void networkCountsAndLabelLengthsAreRejectedBeforeReadingGeometry() {
        var buffer = new net.minecraft.network.FriendlyByteBuf(Unpooled.buffer());
        try {
            buffer.writeUtf("stroke"); buffer.writeByte(0); buffer.writeInt(0xFF000000);
            assertThrows(RuntimeException.class, () -> MapElementCodec.read(buffer));
            buffer.clear(); buffer.writeUtf("label"); buffer.writeByte(2); buffer.writeInt(0xFF000000);
            MapElementCodec.point(buffer, new MapPoint(1, 1)); buffer.writeUtf("a".repeat(CartographyLimits.LABEL_LENGTH + 1));
            assertThrows(RuntimeException.class, () -> MapElementCodec.read(buffer));
            buffer.clear(); buffer.writeUtf("stairs"); buffer.writeUtf("Stairs"); buffer.writeInt(0); buffer.writeVarInt(CartographyLimits.POLYGON_VERTICES + 1);
            assertThrows(RuntimeException.class, () -> MapHotspotCodec.read(buffer));
            buffer.clear(); buffer.writeVarInt(CartographyLimits.WORLD_REGIONS + 1);
            assertThrows(RuntimeException.class, () -> MapWorldRegionCodec.read(buffer));
            buffer.clear(); buffer.writeUtf("base"); buffer.writeBoolean(false); buffer.writeEnum(CartographyDefinition.PageFallback.BASE_PAGE);
            buffer.writeVarInt(CartographyLimits.PAGES + 1);
            byte[] bytes = new byte[buffer.readableBytes()]; buffer.readBytes(bytes);
            assertThrows(RuntimeException.class, () -> CartographyCodec.decode(bytes));
        } finally { buffer.release(); }
    }
    @Test void publicDocumentRoundTripAndHashCheckedOutOfOrderFragments() {
        var book = CartographyFixtures.book(); byte[] bytes = CartographyCodec.encode(book);
        assertEquals(book, CartographyCodec.decode(bytes));
        String hash = CartographyCodec.hash(bytes);
        var transfer = new CartographyFragmentAssembler(hash, bytes.length, 1);
        assertTrue(transfer.accept(0, bytes)); assertTrue(transfer.accept(0, bytes));
        assertEquals(book, transfer.decode());
        byte[] corrupt = bytes.clone(); corrupt[0]++;
        assertThrows(IllegalArgumentException.class, () -> transfer.accept(0, corrupt));
        assertThrows(IllegalArgumentException.class, () -> transfer.accept(1, bytes));
        assertThrows(IllegalArgumentException.class, () -> transfer.accept(0, new byte[1]));
        var corruptTransfer = new CartographyFragmentAssembler(hash, bytes.length, 1);
        corruptTransfer.accept(0, corrupt); assertThrows(IllegalArgumentException.class, corruptTransfer::decode);
    }
    @Test void refusesOversizeAndTrailingDocumentsBeforeInstalling() {
        assertThrows(RuntimeException.class, () -> CartographyCodec.decode(new byte[CartographyLimits.DOCUMENT_BYTES + 1]));
        byte[] original = CartographyCodec.encode(CartographyFixtures.book());
        assertThrows(RuntimeException.class, () -> CartographyCodec.decode(Arrays.copyOf(original, original.length + 1)));
        assertThrows(IllegalArgumentException.class, () -> new CartographyFragmentAssembler("0".repeat(64), CartographyLimits.DOCUMENT_BYTES + 1, CartographyLimits.FRAGMENTS + 1));
    }
    @Test void everyCartographyEditorActionRoundTripsThroughActualCodec() {
        var page = CartographyFixtures.book().pages().getFirst(); var element = page.drawing().elements().getFirst(); var hotspot = page.hotspots().getFirst();
        List<MapEditorAction> actions = List.of(new MapEditorAction.CreateMap(), new MapEditorAction.DisableMap(),
            new MapEditorAction.StartWorldBrush("base", 0xFF123456, 4, true, true, -64, 320),
            new MapEditorAction.ControlWorldBrush(MapEditorAction.ControlWorldBrush.Command.CLOSE),
            new MapEditorAction.SetPlayArea(new net.methanium.veiled.map.model.geometry.RectangleArea(-32, -16, 32, 16)),
            new MapEditorAction.AddPage("floor", "Floor", 1024, 256, new MapProjection(-200, -500, 512, 128, 1, 1)),
            new MapEditorAction.SetPageDimensions("base", 1024, 256, MapEditorAction.SetPageDimensions.Mode.RESAMPLE),
            new MapEditorAction.PaintMapPixels("base", PixelPainting.line(0, 0, 511, 511, 0xFF493426)),
            new MapEditorAction.AddPage("tower", "Tower A"), new MapEditorAction.RemovePage("tower"), new MapEditorAction.RenamePage("base", "Village"),
            new MapEditorAction.SetBasePage("base"), new MapEditorAction.SetMapSettings(true, CartographyDefinition.PageFallback.LAST_OPENED),
            new MapEditorAction.SetPageProjection("base", page.projection()), new MapEditorAction.AddMapElement("base", element),
            new MapEditorAction.SetPageProjection("base", new MapProjection(0, 0, 12, 20, 0, 0.3, -2, 1)),
            new MapEditorAction.SetPageDimensions("base", 512, 256),
            new MapEditorAction.ReplaceMapElement("base", element), new MapEditorAction.RemoveMapElement("base", element.id()),
            new MapEditorAction.AddMapHotspot("base", hotspot), new MapEditorAction.ReplaceMapHotspot("base", hotspot), new MapEditorAction.RemoveMapHotspot("base", hotspot.id()),
            new MapEditorAction.SetPageWorldRegions("base", List.of(new MapWorldRegion("world", 0, -64, 0, 100, 320, 100, 1))),
            new MapEditorAction.PutMapWorldRegion("base", new MapWorldRegion("world", 0, -64, 0, 100, 320, 100, 3)),
            new MapEditorAction.RemoveMapWorldRegion("base", "world"),
            new MapEditorAction.CopyMapDrawing("base", "tower"), new MapEditorAction.CaptureMapCorner("base", "region", true, 1),
            new MapEditorAction.AddReciprocalMapHotspot("base", hotspot, hotspot));
        for (var action : actions) {
            var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
            try {
                var payload = new MapEditorActionPayload(UUID.randomUUID(), 1, action);
                MapEditorActionPayload.CODEC.encode(buffer, payload); assertEquals(payload, MapEditorActionPayload.CODEC.decode(buffer));
                assertFalse(buffer.isReadable());
            } finally { buffer.release(); }
        }
    }
}
