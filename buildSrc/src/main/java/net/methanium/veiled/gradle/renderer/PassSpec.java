package net.methanium.veiled.gradle.renderer;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public record PassSpec(String program, Map<String, String> stages, CapabilityPredicate enabled,
        List<ResourceUse> reads, List<ResourceUse> writes, Map<String, String> defines) {
    public PassSpec {
        Objects.requireNonNull(program);
        stages = Map.copyOf(stages);
        Objects.requireNonNull(enabled);
        reads = List.copyOf(reads);
        writes = List.copyOf(writes);
        defines = Map.copyOf(defines);
    }

    public Map<String, Object> legacyMap() {
        var pass = new LinkedHashMap<String, Object>();
        pass.put("name", program);
        pass.put("stages", stages);
        pass.put("enabled", enabled);
        pass.put("reads", reads.stream().map(use -> use.target().name()).toList());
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
