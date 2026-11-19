package net.methanium.veiled.server.runtime;

import net.methanium.veiled.server.*;

import net.methanium.veiled.server.runtime.*;

import java.util.Collection;
import java.util.List;
import java.util.function.Supplier;
import net.methanium.veiled.hosting.catalogue.release.InstalledMapSelection;
import net.methanium.veiled.infrastructure.world.ResolvedMatchSource;
import net.methanium.veiled.infrastructure.world.api.TemplateWorlds;
import net.methanium.veiled.infrastructure.world.WorldPurpose;
import net.methanium.veiled.infrastructure.world.WorldState;
import net.methanium.veiled.infrastructure.world.template.WorldTemplateStore;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.persistence.MapDefinitionMigration;
import net.methanium.veiled.map.persistence.MapRepository;
import net.methanium.veiled.map.persistence.MapSaveRecovery;
import net.methanium.veiled.map.packageio.InstalledPackageRegistry;

public final class MatchMapSourceAccess {
    private final MapRepository maps;
    private final boolean installedSources;
    private final Supplier<InstalledPackageRegistry.Lease> source;
    private final Supplier<InstalledMapSelection> selection;
    private final Supplier<TemplateWorlds> worldHost;
    private final Supplier<WorldTemplateStore> templates;
    private final Supplier<MapSaveRecovery> recovery;

    public MatchMapSourceAccess(MapRepository maps, boolean installedSources, Supplier<InstalledPackageRegistry.Lease> source,
            Supplier<InstalledMapSelection> selection, Supplier<TemplateWorlds> worldHost,
            Supplier<WorldTemplateStore> templates, Supplier<MapSaveRecovery> recovery) {
        this.maps = maps;
        this.installedSources = installedSources;
        this.source = source;
        this.selection = selection;
        this.worldHost = worldHost;
        this.templates = templates;
        this.recovery = recovery;
    }

    public ResolvedMatchSource retainMatchSource() {
        return installedSources ? new ResolvedMatchSource(source.get().retain()) : null;
    }

    public String hostedMapId() {
        var current = selection.get();
        return current == null ? null : current.mapId();
    }

    public MapDefinition matchMap(String id) {
        if (!installedSources) return maps.get(id);
        var current = source.get();
        return current != null && current.definition().id().equals(id) ? current.definition() : null;
    }

    public MapDefinition requireMatchMap(String id) {
        var map = matchMap(id);
        if (map == null) throw VeiledOperationException.translated("error.veiled.map.unknown_id", id);
        return map;
    }

    public Collection<MapDefinition> matchMaps() {
        if (!installedSources) return maps.all();
        var current = source.get();
        return current == null ? List.of() : List.of(current.definition());
    }

    public boolean hasUsableMapWorld(MapDefinition map) {
        return !recovery.get().blocksMap(map.id()) && !MapDefinitionMigration.isLegacyWorldReference(map)
            && worldHost.get().templateState(map) == WorldState.AVAILABLE;
    }

    public WorldState mapWorldState(MapDefinition map, WorldPurpose purpose) {
        return worldHost.get().templateState(map, purpose);
    }

    public WorldTemplateStore.TemplateValidation validateMapTemplate(MapDefinition map) {
        return templates.get().validate(map.worldTemplateId(), map.artifactRevision(), true);
    }

    public String mapRecoveryProblem(String mapId) { return recovery.get().problemForMap(mapId); }
}
