package net.methanium.veiled.hosting.catalogue.release;

import net.methanium.veiled.hosting.catalogue.archive.PackagePaths;

import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

public record LobbyContentRequirements(int schema, List<RegistryRequirement> registryEntries,
        List<ProviderRequirement> providers, String acousticSemantics, String navigationSemantics) {
    public static final int SCHEMA = 1;
    public static final int MAX_ENTRIES = 16_384;
    public static final int MAX_PROVIDERS = 1024;
    private static final Pattern CONTENT_ID = Pattern.compile("[a-z0-9_.-]+:[a-z0-9/._-]+");
    private static final Pattern PROVIDER_ID = Pattern.compile("[a-z][a-z0-9_-]{0,63}");
    private static final Set<String> REGISTRIES = Set.of("block", "block_entity_type", "entity_type", "fluid",
        "item", "data_component_type", "mob_effect", "attribute", "worldgen/biome", "worldgen/structure",
        "worldgen/structure_piece", "point_of_interest_type", "potion", "sound_event", "particle_type",
        "villager_profession", "villager_type", "banner_pattern", "cat_variant", "chicken_variant", "cow_variant",
        "damage_type", "enchantment", "frog_variant", "instrument", "jukebox_song", "painting_variant", "pig_variant",
        "wolf_variant", "wolf_sound_variant", "zombie_nautilus_variant", "memory_module_type", "loot_table");

    public LobbyContentRequirements {
        if (schema != SCHEMA || registryEntries.size() > MAX_ENTRIES || providers.size() > MAX_PROVIDERS) {
            throw new IllegalArgumentException("Invalid lobby content requirements");
        }
        registryEntries = List.copyOf(registryEntries);
        providers = List.copyOf(providers);
        requireContract(acousticSemantics);
        requireContract(navigationSemantics);
        requireSorted(registryEntries.stream().map(entry -> entry.registry() + ":" + entry.id()).toList());
        requireSorted(providers.stream().map(ProviderRequirement::providerId).toList());
    }

    public record RegistryRequirement(String registry, String id, String definitionDigest) {
        public RegistryRequirement {
            if (!supportsRegistry(registry) || !validId(id)) {
                throw new IllegalArgumentException("Invalid lobby content entry");
            }
            PackagePaths.requireHash(definitionDigest);
        }
    }

    public record ProviderRequirement(String providerId, String behaviorContract) {
        public ProviderRequirement {
            if (providerId == null || !PROVIDER_ID.matcher(providerId).matches()) {
                throw new IllegalArgumentException("Invalid lobby content provider");
            }
            requireContract(behaviorContract);
        }
    }

    public static boolean validId(String id) {
        return id != null && id.length() <= 256 && CONTENT_ID.matcher(id).matches();
    }

    public static boolean supportsRegistry(String name) {
        return name != null && REGISTRIES.contains(name);
    }

    private static void requireContract(String contract) {
        if (contract == null || contract.length() > 256 || contract.isBlank() || contract.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("Invalid lobby content contract");
        }
    }

    private static void requireSorted(List<String> keys) {
        String previous = "";
        for (String key : keys) {
            if (previous.compareTo(key) >= 0) throw new IllegalArgumentException("Unsorted or duplicate lobby content requirements");
            previous = key;
        }
    }
}
