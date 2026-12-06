package net.methanium.veiled.gradle.renderer;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public record PassSpec(String program, Map<String, String> stages, CapabilityPredicate enabled,
        List<ResourceUse> reads, List<ResourceUse> writes, Map<String, String> defines) {
    public PassSpec {
        Objects.requireNonNull(program);
        stages = Collections.unmodifiableMap(new LinkedHashMap<>(stages));
        reads = List.copyOf(reads);
        writes = List.copyOf(writes);
        defines = Collections.unmodifiableMap(new LinkedHashMap<>(defines));
    }

    public Map<String, Object> legacyMap() {
        var pass = new LinkedHashMap<String, Object>();
        pass.put("name", program);
        pass.put("stages", stages);
        pass.put("enabled", enabled);
        pass.put("reads", reads.stream().filter(use -> use.access() != ResourceUse.Access.DIMENSIONS)
            .map(use -> use.target().name()).distinct().toList());
        if (stages.containsKey("csh")) {
            pass.put("version", 430);
            pass.put("writes", writes.stream().map(use -> use.target().name()).toList());
            pass.put("grid", false);
        } else {
            pass.put("version", 330);
            pass.put("outputs", List.of(writes.stream().map(use -> use.target().name()).toList()));
        }
        if (!defines.isEmpty()) pass.put("bindings", defines);
        return pass;
    }
}
