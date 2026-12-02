package net.methanium.veiled.network.payload.gameplay.spatial;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.network.codec.gameplay.PortalProjectionWire;
import net.methanium.veiled.spatial.portal.PortalProjectionHeader;
import net.methanium.veiled.spatial.portal.PortalProjectionHeader.Address;
import net.methanium.veiled.spatial.portal.PortalProjectionKey;
import net.methanium.veiled.spatial.portal.PortalProjectionPage;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

public final class PortalProjectionPayload {
    private PortalProjectionPayload() {}

    public enum Status { LOADING, ACTIVE, RETIRED, STAGED }

    private static Status status(int index) {
        if (index < 0 || index >= Status.values().length) throw new IllegalArgumentException("Invalid portal projection status");
        return Status.values()[index];
    }

    public record Header(UUID request, PortalProjectionHeader header, Status status) implements CustomPacketPayload {
        public static final Type<Header> TYPE = new Type<>(Veiled.id("portal_projection_header_v1"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Header> CODEC = StreamCodec.of((out, value) -> {
            out.writeUUID(value.request());
            PortalProjectionWire.writeHeader(out, value.header());
            out.writeVarInt(value.status().ordinal());
        }, in -> new Header(in.readUUID(), PortalProjectionWire.readHeader(in), PortalProjectionPayload.status(in.readVarInt())));

        public Header {
            Objects.requireNonNull(status);
            Objects.requireNonNull(request);
            Objects.requireNonNull(header);
        }

        @Override public Type<Header> type() { return TYPE; }
    }

    public record Page(UUID request, PortalProjectionHeader header, PortalProjectionPage page) implements CustomPacketPayload {
        public static final Type<Page> TYPE = new Type<>(Veiled.id("portal_projection_page_v1"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Page> CODEC = StreamCodec.of((out, value) -> {
            out.writeUUID(value.request());
            PortalProjectionWire.writeHeader(out, value.header());
            PortalProjectionWire.writeAddress(out, value.page().address());
            out.writeVarInt(value.page().kind().ordinal());
            out.writeByteArray(value.page().bytes());
            out.writeVarInt(value.page().proof().size());
            for (var hash : value.page().proof()) out.writeUtf(hash, 64);
        }, in -> {
            UUID request = in.readUUID();
            var header = PortalProjectionWire.readHeader(in);
            var address = PortalProjectionWire.readAddress(in);
            int kind = in.readVarInt();
            if (kind < 0 || kind >= PortalProjectionPage.Kind.values().length)
                throw new IllegalArgumentException("Invalid portal page kind");
            byte[] bytes = in.readByteArray(PortalProjectionPage.MAX_BYTES);
            int count = in.readVarInt();
            if (count < 0 || count > 63) throw new IllegalArgumentException("Invalid portal page proof length");
            var proof = new ArrayList<String>(count);
            for (int index = 0; index < count; index++) proof.add(in.readUtf(64));
            return new Page(request, header, new PortalProjectionPage(header.key(), address,
                PortalProjectionPage.Kind.values()[kind], bytes, proof));
        });

        public Page {
            Objects.requireNonNull(request);
            Objects.requireNonNull(header);
            Objects.requireNonNull(page);
            if (!page.key().equals(header.key()) || !header.coverage().contains(page.address()))
                throw new IllegalArgumentException("Portal page does not match its header");
        }

        @Override public Type<Page> type() { return TYPE; }
    }

    public record Request(UUID request, PortalProjectionKey key, Identifier dimension, List<Address> addresses)
            implements CustomPacketPayload {
        public static final Type<Request> TYPE = new Type<>(Veiled.id("portal_projection_request_v1"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Request> CODEC = StreamCodec.of((out, value) -> {
            out.writeUUID(value.request());
            PortalProjectionWire.writeKey(out, value.key());
            out.writeIdentifier(value.dimension());
            out.writeVarInt(value.addresses().size());
            for (var address : value.addresses()) PortalProjectionWire.writeAddress(out, address);
        }, in -> {
            UUID request = in.readUUID();
            var key = PortalProjectionWire.readKey(in);
            var dimension = in.readIdentifier();
            int count = in.readVarInt();
            if (count < 1 || count > 8) throw new IllegalArgumentException("Invalid portal request length");
            var addresses = new ArrayList<Address>(count);
            for (int index = 0; index < count; index++) addresses.add(PortalProjectionWire.readAddress(in));
            return new Request(request, key, dimension, addresses);
        });

        public Request {
            Objects.requireNonNull(request);
            Objects.requireNonNull(key);
            Objects.requireNonNull(dimension);
            addresses = List.copyOf(addresses);
            if (addresses.isEmpty() || addresses.size() > 8 || new HashSet<>(addresses).size() != addresses.size())
                throw new IllegalArgumentException("Invalid portal request addresses");
        }

        @Override public Type<Request> type() { return TYPE; }
    }

    public record Installed(UUID request, PortalProjectionHeader header, Address address) implements CustomPacketPayload {
        public static final Type<Installed> TYPE = new Type<>(Veiled.id("portal_projection_installed_v1"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Installed> CODEC = StreamCodec.of((out, value) -> {
            out.writeUUID(value.request());
            PortalProjectionWire.writeHeader(out, value.header());
            PortalProjectionWire.writeAddress(out, value.address());
        }, in -> new Installed(in.readUUID(), PortalProjectionWire.readHeader(in), PortalProjectionWire.readAddress(in)));

        public Installed {
            Objects.requireNonNull(request);
            if (!Objects.requireNonNull(header).coverage().contains(Objects.requireNonNull(address)))
                throw new IllegalArgumentException("Portal receipt is outside coverage");
        }

        @Override public Type<Installed> type() { return TYPE; }
    }
}
