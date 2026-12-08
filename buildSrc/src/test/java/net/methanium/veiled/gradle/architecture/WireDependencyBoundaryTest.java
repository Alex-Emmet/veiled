package net.methanium.veiled.gradle.architecture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.spi.ToolProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class WireDependencyBoundaryTest {
    @TempDir Path temp;

    @Test
    void reportsCompiledPayloadAndSharedContractEdges() throws Exception {
        var classes = compile(
            "server.sample.Service",
            "spatial.navigation.sample.SharedValue",
            "network.payload.sample.GoodPayload:spatial.navigation.sample.SharedValue",
            "network.payload.sample.BadPayload:server.sample.Service",
            "spatial.acoustic.sample.BadValue:server.sample.Service");
        var violations = WireDependencyBoundary.violations(jdeps(classes));
        assertEquals(2, violations.size());
        assertTrue(violations.stream().anyMatch(line -> line.contains("BadPayload") && line.contains("server.sample.Service")));
        assertTrue(violations.stream().anyMatch(line -> line.contains("BadValue") && line.contains("server.sample.Service")));
    }

    @Test
    void reportsMissingSharedTypeInCompiledPayload() throws Exception {
        var classes = compile("spatial.navigation.sample.SharedValue",
            "network.payload.sample.GoodPayload:spatial.navigation.sample.SharedValue");
        assertTrue(WireDependencyBoundary.violations(jdeps(classes)).isEmpty());
        Files.delete(classes.resolve("net/methanium/veiled/spatial/navigation/sample/SharedValue.class"));
        var violations = WireDependencyBoundary.violations(jdeps(classes));
        assertEquals(1, violations.size());
        assertTrue(violations.get(0).contains("GoodPayload") && violations.get(0).contains("not found"));
    }

    private Path compile(String... fixtures) throws Exception {
        var classes = Files.createDirectory(temp.resolve("classes"));
        var args = new ArrayList<>(List.of("-d", classes.toString()));
        for (String fixture : fixtures) {
            var parts = fixture.split(":");
            int separator = parts[0].lastIndexOf('.');
            String type = parts[0].substring(separator + 1);
            String owner = "net.methanium.veiled." + parts[0].substring(0, separator);
            String dependency = parts.length == 1 ? "" : "public net.methanium.veiled." + parts[1] + " value;";
            var source = temp.resolve(type + ".java");
            Files.writeString(source, "package " + owner + "; public final class " + type + " {" + dependency + "}");
            args.add(source.toString());
        }
        assertEquals(0, javax.tools.ToolProvider.getSystemJavaCompiler().run(null, null, null, args.toArray(String[]::new)));
        return classes;
    }

    private static String jdeps(Path classes) {
        var stdout = new StringWriter();
        var stderr = new StringWriter();
        assertEquals(0, ToolProvider.findFirst("jdeps").orElseThrow().run(new PrintWriter(stdout), new PrintWriter(stderr),
            "-verbose:class", "-filter:none", classes.toString()), stderr::toString);
        return stdout.toString();
    }
}
