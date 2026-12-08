package net.methanium.veiled.client.atmosphere;

import java.util.regex.Pattern;
import net.irisshaders.iris.shaderpack.include.AbsolutePackPath;
import net.irisshaders.iris.shaderpack.include.IncludeGraph;

public enum VeiledPackIdentity {
    OTHER,
    HOST,
    STANDALONE,
    UNSUPPORTED;

    private static final String MARKER = "VEILED_RENDERER_CONTRACT";
    private static final String NAMESPACE = "net.methanium.veiled.low_light";
    private static final Pattern CONTRACT = Pattern.compile("// " + MARKER
        + " namespace=" + Pattern.quote(NAMESPACE) + " schema=" + RendererContract.SCHEMA
        + " abi=([1-9][0-9]*) flavor=(veiled|standalone)");

    public static VeiledPackIdentity inspect(IncludeGraph graph) {
        var nodes = graph.getNodes();
        var marker = nodes.get(AbsolutePackPath.fromAbsolutePath("/lib/pipeline/generated_contract.glsl"));
        var features = nodes.get(AbsolutePackPath.fromAbsolutePath("/lib/pipeline/features.glsl"));
        boolean recognizedFeatures = features != null && features.getLines().contains("#define VEILED_PIPELINE_FEATURES_GLSL");
        boolean recognizedMarker = marker != null && marker.getLines().stream()
            .anyMatch(line -> line.contains(MARKER) || line.contains(NAMESPACE));
        if (!recognizedFeatures && !recognizedMarker) return OTHER;
        if (marker == null || marker.getLines().isEmpty()) return UNSUPPORTED;

        var lines = marker.getLines();
        var contract = CONTRACT.matcher(lines.getFirst());
        if (!contract.matches() || nodes.values().stream().flatMap(node -> node.getLines().stream())
                .filter(line -> line.contains(MARKER)).limit(2).count() != 1) {
            return UNSUPPORTED;
        }

        boolean host = contract.group(2).equals("veiled");
        if (host != lines.contains("#define VEILED_HOST_BUILD 1")) return UNSUPPORTED;
        if (!host) return STANDALONE;

        return contract.group(1).equals(Integer.toString(RendererContract.ABI)) ? HOST : UNSUPPORTED;
    }
}
