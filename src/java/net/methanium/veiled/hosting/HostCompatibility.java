package net.methanium.veiled.hosting;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import net.fabricmc.loader.api.FabricLoader;
import net.methanium.veiled.infrastructure.acoustic.geometry.PagedAcousticFile;
import net.methanium.veiled.infrastructure.world.compilation.RuntimePreparationPlanCodec;
import net.methanium.veiled.hosting.catalogue.release.MapCompatibility;
import net.methanium.veiled.hosting.catalogue.release.MapContentProfile;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.infrastructure.navigation.geometry.*;
import net.methanium.veiled.infrastructure.navigation.compilation.*;
import net.methanium.veiled.infrastructure.navigation.graph.*;
import net.methanium.veiled.infrastructure.navigation.search.*;
import net.methanium.veiled.infrastructure.navigation.runtime.*;
import net.methanium.veiled.infrastructure.navigation.storage.*;
import net.methanium.veiled.infrastructure.navigation.page.PagedNavigationFile;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.state.properties.Property;

public final class HostCompatibility {
    private static final MapCompatibility BASE=load();
    private HostCompatibility() {}
    public static MapCompatibility current(List<String> stems) {
        return new MapCompatibility(BASE.minecraftVersion(),BASE.mapSchema(),BASE.acousticFormat(),BASE.navigationFormat(),BASE.movementProfile(),
            BASE.veiledBuildFingerprint(),BASE.registryProfileFingerprint(),stems,BASE.runtimePreparationFormat(),BASE.productRevisionFormat());
    }
    private static MapCompatibility load() {
        try (var input = HostCompatibility.class.getResourceAsStream("/veiled-host-build.properties")) {
            if (input == null) throw new IllegalStateException("Missing host build fingerprint");
            var build = new Properties(); build.load(input);
            String mods = FabricLoader.getInstance().getAllMods().stream()
                .map(mod -> mod.getMetadata().getId() + ":" + mod.getMetadata().getVersion().getFriendlyString()).sorted()
                .collect(java.util.stream.Collectors.joining("\n"));
            String registry = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(mods.getBytes(StandardCharsets.UTF_8)));
            String content=contentProfile();
            net.methanium.veiled.Veiled.LOGGER.info("Host compatibility: build={}, content={}, installed mods={}",build.getProperty("fingerprint"),content,registry);
            return new MapCompatibility(net.minecraft.SharedConstants.getCurrentVersion().name(), MapDefinition.CARTOGRAPHY_ARCHIVE_SCHEMA,
                PagedAcousticFile.FORMAT_VERSION, PagedNavigationFile.INDEXED_CORRIDOR_ENVELOPE_FORMAT,
                PagedNavigationFile.movement(PagedNavigationFile.INDEXED_CORRIDOR_ENVELOPE_FORMAT).id(),
                Objects.requireNonNull(build.getProperty("fingerprint")), content, List.of("minecraft:overworld"),
                RuntimePreparationPlanCodec.FORMAT_VERSION, MapCompatibility.PRODUCT_REVISION_FORMAT);
        } catch (java.io.IOException | java.security.NoSuchAlgorithmException failure) { throw new IllegalStateException("Cannot identify host profile", failure); }
    }

    private static String contentProfile() {
        var entries=new TreeMap<String,String>();
        for (Registry<?> registry:List.of(BuiltInRegistries.BLOCK,BuiltInRegistries.BLOCK_ENTITY_TYPE,BuiltInRegistries.ENTITY_TYPE,
                BuiltInRegistries.FLUID,BuiltInRegistries.ITEM,BuiltInRegistries.DATA_COMPONENT_TYPE,BuiltInRegistries.MOB_EFFECT,BuiltInRegistries.ATTRIBUTE)) {
            String name=registry.key().identifier().getPath();
            for (var id:registry.keySet()) entries.put(name+"/"+id,"");
        }
        for (var block:BuiltInRegistries.BLOCK) {
            String properties=block.getStateDefinition().getProperties().stream().map(HostCompatibility::propertyDefinition).sorted()
                .collect(java.util.stream.Collectors.joining(";"));
            entries.put("block/"+BuiltInRegistries.BLOCK.getKey(block),properties);
        }
        var providers=new TreeMap<String,String>();
        var behaviors=new TreeMap<String,String>();
        for (var mod:FabricLoader.getInstance().getAllMods()) {
            var metadata=mod.getMetadata();
            String identity=metadata.getId()+":"+metadata.getVersion().getFriendlyString();
            providers.put(metadata.getId(),identity);
            for (String alias:metadata.getProvides()) providers.putIfAbsent(alias,identity);
            if (metadata.containsCustomValue("veiled:map-content")) {
                var contract=metadata.getCustomValue("veiled:map-content");
                if (contract.getType()!=net.fabricmc.loader.api.metadata.CustomValue.CvType.STRING || contract.getAsString().isBlank())
                    throw new IllegalStateException("Invalid map-content contract for " + metadata.getId());
                behaviors.put(metadata.getId(),contract.getAsString());
            }
        }
        return MapContentProfile.fingerprint(entries,providers,behaviors);
    }

    private static <T extends Comparable<T>> String propertyDefinition(Property<T> property) {
        return property.getName()+"="+property.getPossibleValues().stream().map(property::getName).sorted()
            .collect(java.util.stream.Collectors.joining(","));
    }
}
