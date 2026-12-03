package net.methanium.veiled.map.validation;

import com.google.gson.JsonParser;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.map.model.geometry.PlayArea;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;

public final class MapOpticalPaletteValidator {
    private static final String CATALOGUE = "/veiled-presentation/optical-catalogue.json";
    private static final int MAX_WARNINGS = 24;

    public enum Path {
        DIRECT_VISIBILITY, LOCAL_EMISSION, SECONDARY_TRANSPORT, SECONDARY_SURFACE,
        CELESTIAL_TRANSMISSION, REFLECTION_GEOMETRY, MATERIAL_RESPONSE
    }

    public enum Evidence { DECLARED, BOUNDED, UNKNOWN, REQUIRES_CLIENT }

    public record PaletteEntry(String stateKey, long occurrences, IssueLocation example, Map<Path, Evidence> paths) {
        public PaletteEntry { paths = Map.copyOf(paths); }
    }

    public record Report(String fingerprint, List<PaletteEntry> inventory, List<ValidationIssue> warnings) {
        public Report {
            inventory = List.copyOf(inventory);
            warnings = List.copyOf(warnings);
        }
    }

    private record Rule(Map<String, String> properties, String visibility, String transport,
            boolean reflectanceKnown, String emitter, String emitterGeometry, String shape, boolean celestialThinSheet) {}

    private record Catalogue(String fingerprint, Map<String, List<Rule>> byBlock) {}

    private static final class Packaged {
        private static final Catalogue CATALOGUE_DATA = loadCatalogue();
    }

    private final PlayArea area;
    private final int minY, maxY;
    private final Map<BlockState, Occurrence> states = new IdentityHashMap<>();
    private final boolean[] horizontal = new boolean[16 * 16];
    private int sectionX, sectionY, sectionZ;
    private boolean haveColumn;

    private static final class Occurrence {
        final IssueLocation example;
        long count;

        Occurrence(IssueLocation example) { this.example = example; }
    }

    public MapOpticalPaletteValidator(PlayArea area, int minY, int maxY) {
        this.area = area;
        this.minY = minY;
        this.maxY = maxY;
    }

    public void beginSection(int x, int y, int z) {
        if (!haveColumn || sectionX != x || sectionZ != z) {
            for (int dz = 0; dz < 16; dz++) {
                for (int dx = 0; dx < 16; dx++) horizontal[dz * 16 + dx] = area.contains(x + dx, z + dz);
            }
            sectionX = x;
            sectionZ = z;
            haveColumn = true;
        }
        sectionY = y;
    }

    public void accept(int x, int y, int z, BlockState state) {
        if (state.isAir() || sectionY + y < minY || sectionY + y > maxY || !horizontal[z * 16 + x]) return;
        var occurrence = states.get(state);
        if (occurrence == null) {
            occurrence = new Occurrence(new IssueLocation(sectionX + x, sectionY + y, sectionZ + z));
            states.put(state, occurrence);
        }
        occurrence.count++;
    }

    public Report report() {
        var catalogue = Packaged.CATALOGUE_DATA;
        if (catalogue == null) return null;
        var gaps = new ArrayList<ValidationIssue>();
        var inventory = states.entrySet().stream().sorted(Comparator
                .<Map.Entry<BlockState, Occurrence>>comparingLong(entry -> entry.getValue().count).reversed()
                .thenComparing(entry -> entry.getKey().toString()))
            .map(entry -> inspect(catalogue, entry.getKey(), entry.getValue(), gaps)).toList();
        if (gaps.size() <= MAX_WARNINGS) return new Report(catalogue.fingerprint(), inventory, gaps);
        var shown = new ArrayList<>(gaps.subList(0, MAX_WARNINGS));
        shown.add(new ValidationIssue(IssueSeverity.WARNING, "map.optical.catalogue_omitted", "optical.palette",
            List.of(Integer.toString(gaps.size() - MAX_WARNINGS))));
        return new Report(catalogue.fingerprint(), inventory, shown);
    }

    private static PaletteEntry inspect(Catalogue catalogue, BlockState state, Occurrence occurrence, List<ValidationIssue> gaps) {
        var block = BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
        var properties = new TreeMap<String, String>();
        for (var property : state.getProperties()) properties.put(property.getName(), valueName(state, property));
        var key = new StringBuilder(block);
        properties.forEach((name, value) -> key.append(':').append(name).append('=').append(value));
        String stateKey = key.toString();

        var rules = catalogue.byBlock().get(block);
        var rule = rules == null ? null : rules.stream()
            .filter(candidate -> properties.entrySet().containsAll(candidate.properties().entrySet())).findFirst().orElse(null);
        if (rule == null) {
            gaps.add(issue(stateKey, "unmapped", occurrence));
        } else {
            if (rule.visibility().equals("unknown")) gaps.add(issue(stateKey, "visibility", occurrence));
            if (!rule.transport().equals("exact")) gaps.add(issue(stateKey, "transport", occurrence));
            if (state.canOcclude() && !rule.reflectanceKnown()) gaps.add(issue(stateKey, "reflectance", occurrence));
            if (state.getLightEmission() > 0 && !rule.emitter().equals("quadrature")) {
                gaps.add(issue(stateKey, "emission", occurrence));
            }
        }
        return new PaletteEntry(stateKey, occurrence.count, occurrence.example, capabilities(rule, state.getLightEmission() > 0));
    }

    private static Map<Path, Evidence> capabilities(Rule rule, boolean emits) {
        var paths = new EnumMap<Path, Evidence>(Path.class);
        for (var path : Path.values()) paths.put(path, Evidence.UNKNOWN);
        if (!emits) paths.put(Path.LOCAL_EMISSION, Evidence.DECLARED);
        if (rule == null) return paths;

        var geometry = switch (rule.visibility()) {
            case "voxel" -> Evidence.DECLARED;
            case "bounded" -> Evidence.BOUNDED;
            case "baked", "cutout", "volume" -> Evidence.REQUIRES_CLIENT;
            default -> Evidence.UNKNOWN;
        };
        paths.put(Path.DIRECT_VISIBILITY, geometry);
        paths.put(Path.REFLECTION_GEOMETRY, geometry);
        paths.put(Path.CELESTIAL_TRANSMISSION, rule.celestialThinSheet() ? Evidence.REQUIRES_CLIENT : geometry);
        if (emits && rule.emitter().equals("quadrature")) {
            paths.put(Path.LOCAL_EMISSION, rule.emitterGeometry().equals("bakedBounds") ? Evidence.REQUIRES_CLIENT : Evidence.DECLARED);
        }
        paths.put(Path.SECONDARY_TRANSPORT, switch (rule.transport()) {
            case "exact" -> Evidence.DECLARED;
            case "bounded" -> Evidence.BOUNDED;
            default -> Evidence.UNKNOWN;
        });
        if (rule.transport().equals("exact")
                && (rule.shape().equals("opaqueCube") || rule.shape().equals("boundaryPlane"))) {
            paths.put(Path.SECONDARY_SURFACE, Evidence.REQUIRES_CLIENT);
        }
        if (rule.reflectanceKnown()) paths.put(Path.MATERIAL_RESPONSE, Evidence.REQUIRES_CLIENT);
        return paths;
    }

    private static <T extends Comparable<T>> String valueName(BlockState state, Property<T> property) {
        return property.getName(state.getValue(property));
    }

    private static ValidationIssue issue(String key, String gap, Occurrence occurrence) {
        return new ValidationIssue(IssueSeverity.WARNING, "map.optical.catalogue_" + gap, "optical.palette[" + key + "]",
            List.of(key, Long.toString(occurrence.count)), occurrence.example);
    }

    private static Catalogue loadCatalogue() {
        try (var stream = MapOpticalPaletteValidator.class.getResourceAsStream(CATALOGUE)) {
            if (stream == null) throw new IllegalStateException("Missing " + CATALOGUE);
            var contents = JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
            if (contents.get("schemaVersion").getAsInt() != 4) throw new IllegalStateException("Unsupported optical catalogue schema");
            var rules = new HashMap<String, List<Rule>>();
            for (var element : contents.getAsJsonArray("descriptors")) {
                var descriptor = element.getAsJsonObject();
                String visibility = descriptor.get("visibilityKind").getAsString();
                String transport = descriptor.get("transportKind").getAsString();
                boolean reflectance = descriptor.get("reflectanceKnown").getAsBoolean();
                String emitter = descriptor.get("emitterKind").getAsString();
                String emitterGeometry = descriptor.get("emitterGeometry").getAsString();
                String shape = descriptor.get("shape").getAsString();
                boolean thinSheet = descriptor.get("celestialThinSheet").getAsBoolean();
                for (var entry : descriptor.getAsJsonArray("blocks")) {
                    var selector = entry.getAsString().split(":");
                    var properties = new HashMap<String, String>();
                    for (int i = 2; i < selector.length; i++) {
                        var property = selector[i].split("=", 2);
                        properties.put(property[0], property[1]);
                    }
                    rules.computeIfAbsent(selector[0] + ":" + selector[1], ignored -> new ArrayList<>())
                        .add(new Rule(Map.copyOf(properties), visibility, transport, reflectance, emitter, emitterGeometry, shape, thinSheet));
                }
            }
            rules.replaceAll((id, options) -> options.stream()
                .sorted(Comparator.<Rule>comparingInt(rule -> rule.properties().size()).reversed()).toList());
            return new Catalogue(contents.get("fingerprint").getAsString(), Map.copyOf(rules));
        } catch (java.io.IOException | RuntimeException failure) {
            Veiled.LOGGER.warn("Could not load optical catalogue for publication diagnostics", failure);
            return null;
        }
    }
}
