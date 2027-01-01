# Veiled

Veiled is a Fabric social-deduction game inspired by Werewolf. Each server runs one authoritative match with hidden roles, abilities, meetings, ordered votes, executions and information effects.

## Service verification

Run `bash scripts/verify-services.sh` with Java 25, or inside `nix develop`.
This Java-only Gradle root does not configure Fabric. It checks the shared
hosting dependency boundary, runs service tests and builds the relay JAR at
`services/build/relay-server/libs/`. Dependency verification comes from
`gradle/verification-metadata.xml`; the script copies it before each run.

## Local multiplayer

Run `bash scripts/starteight.sh` inside `nix develop` to start a local server and seven clients. Use `-t` to skip tests and optional checks, `-s` to skip the server, or supply a different client count.

The clients open after the local server is ready and join automatically after Minecraft's first-run setup. Each client keeps its own settings and logs under `run/starteight/`. The server writes to `server.log`.

Dedicated servers advertise a local join route by default. Set `enabled=false` in `config/veiled-lan.properties` to disable it. Set `interface=<network interface name>` in the same file to restrict multicast announcements to one interface. A server bound to a specific address advertises only on that address's interface.

### Low-light shader

`./gradlew runClient` loads Sodium and Iris and enables **Veiled Low Light.zip** by default for a new development client. Change the selection under **Options → Video Settings → Shader Packs**.

For a separate Fabric 26.3 client, install Sodium 0.9.2 and Iris 1.11.7 in its `mods` directory and select the OpenGL graphics backend. Run `./gradlew veiledShaderpack` and put `build/distributions/Veiled Low Light.zip` in that client's `shaderpacks` directory. Build with `-PveiledShaderTarget=standalone` for a client without Veiled's Iris bridge. `Veiled Low Light Standalone.zip` omits host-dependent rendering and image allocation.

Veiled Low Light uses Minecraft's block and sky light levels with time, moon phase and weather to estimate scene lighting. Dark adaptation recovers over tens of seconds and fades quickly in bright light. The shader reduces colour and fine detail in dim areas while lantern-lit areas retain colour. The peripheral response is centered on the crosshair. Bright sources bloom more near the center of the view, and visible shafts cast a softer glow into the surrounding fog.

Held lights can illuminate nearby surfaces in first person. When the server has placed a light block for a held match lantern, that block supplies the lighting for the holder and other players. Rain and snow use Minecraft's precipitation geometry. Rain dims the sky and thickens fog when fog is enabled.

Celestial and cloud shadows are on by default. The celestial map is unwarped by default. Increasing **Shadow map distortion** concentrates texels near its center. The shader compares each sampled depth against the receiving face. Shadow filter quality controls how many paired samples smooth the edge. Celestial contact shadows and shadow-map sampling in fog are optional. **Variable celestial penumbra** softens shadows as receiver and blocker separate. **Colored celestial shadows** uses a separate layer image for up to three supported stained glass pane crossings. Unknown layers or overflow ahead of the receiver select ordinary opaque shadowing.

**Performance** adds colored block light and scene temporal antialiasing with the lowest celestial shadow filter quality. **Balanced** adds filtered bloom, layered atmosphere and actor occlusion with a higher shadow filter quality. Both presets preserve appearance settings. The captured light volume tints Minecraft block lighting, approximates partial blocks and fades to Minecraft lighting near its limits. Fog can sample the same volume with **Local lights in fog**.

Scene temporal antialiasing requires the Veiled client, Iris per-buffer blending and classic transparency. It resolves before dark adaptation and visual persistence. Clear sky reprojects by camera rotation. Clouds use a separate history with cloud depth and advection. With at least 25 color buffers, supported opaque actor model parts use previous poses. Planar mirrors can reuse history for a single static hit or a supported rigid actor part that only translates. Reflected rotation, deformation and paths with multiple bounces stay reactive. Photograph and panorama views use zero jitter. LPV and TAA default to off.

**Layered atmosphere** applies fog and clouds at the depth of transparent surfaces. It requires the Veiled client and Iris per-buffer blending. **Traced local lights** requires LPV and uses loaded terrain to estimate lighting and soft shadows. The default emitter reach is six blocks. Map authors can set source reach in `shaderpacks/veiled-low-light/materials/emitter-reach.json` before building the pack. The light volume width controls where receivers can sample the traced result. The inner widths shown in shader settings are maximums because terrain capture and missing geometry can reduce coverage. The 80³ reference volume extends exact terrain coverage where the active scene supplies the required data. At other volume sizes, eligible matte receivers can use a bounded diffuse result when incomplete terrain visibility fits the error budget. Other incomplete receivers fall back to Minecraft lighting. Cells in the FP32 secondary field fade in independently after their error bounds meet the radiance budget. **Actor shadows** adds posed actors to direct-light visibility independently of reflections and spends one work allowance across samples and emitters. If actor visibility is unavailable for a sample, that sample keeps its terrain visibility and the completed actor shadow samples still contribute.

**Authored reflections** requires traced local lights. It traces supported baked terrain and posed actors inside the loaded trace window, with configurable continuation and traversal limits. Rays account for air and supported water intervals. Supported stained glass cubes filter light along a straight path when the active baked model certifies a translucent volume. Reflected and refracted rays can sample the sky through a certified open-air column. An incomplete reflection falls back to the primary surface. A ray that reaches the bounce limit uses the authored terminal response. Solid surfaces are matte by default. Map authors can specify per-block strength and blur, use a texture-aligned legacy control sprite, or opt a block into a GGX material. The built-in iron block uses the authored physical response, including when held or dropped. Block-atlas item quads can also use the authored control sprite. [Surface catalogue](src/asset-source/veiled/surfaces/catalogue.json)

**Filtered bloom** is enabled in Balanced and uses a separate highlight pyramid when light glare is enabled and Iris provides at least 24 named color targets. In the host pack, **Shader Pack Settings → Veiled appearance** applies bloom threshold, transition width, strength and underwater fog strength on the next render without rebuilding the shader pipeline. The bloom settings apply to both filters. Use the render diagnostics to inspect bright extraction, pyramid levels, reconstructed bloom and shaft glare.

Run `./gradlew shaderCheck` to check both the packaged renderer contract and shader math, and to compile the explicit GLSL variants with `glslangValidator`. The report `build/reports/shaderpass-profiles-veiled.json` records schedules, image allocations and active bindings. The client logs requested and effective options when loading the pack. The JVM flag `-Dveiled.shader.timings=true` records the pipeline's nominal color and image allocations and samples optical-scene publication, GPU pass groups, and individual dispatches and draws every 30 frames. JFR records Iris reload stages and the first primary world render after pipeline preparation.

Run `./gradlew reportVeiledRendererMemory` in the Nix dev shell to write `build/reports/renderer/logical-storage.md`. It counts one logical copy per Iris framebuffer slot and lists the full-weight traced-light span for each LPV size.

Clouds follow the openings and drift of Minecraft's cloud texture. **Volumetric clouds** gives the same pattern a vertical layer using the server scale. **Round sun** and **Round moon** change the shape of the celestial discs. Volumetric clouds remain opt-in.

Servers can set any of these values in `config/veiled/shader-atmosphere.properties`.

```properties
fog-density=0.35
cloud-density=0.65
cloud-scale=1
```

Fog and cloud density accept numbers between 0 and 1. A fog density of 0 gives clear air. At 1, fog limits visibility to a few blocks. Sun, moon, and held lights scatter through fog. Structures and clouds shape the light shafts. Enable **Shadow map in fog** to let nearby structures outside the camera view block shafts, or **Local lights in fog** to scatter light from visible emitters. A cloud density of 0 clears the sky. Cloud scale ranges from 0.25 to 4 and changes the size of the cloud pattern and the thickness of volumetric clouds. Iris clients with Veiled receive these values on join and at match activation, so the server can change conditions for the next match. Omitted values use the defaults shown above, including with the standalone pack.

The shader uses the world clock to vary fog density by up to 0.045 and cloud density by up to 0.085 above or below their configured values. Conditions blend into the next day's values shortly before dawn. Exact densities of 0 and 1 stay fixed, and cloud scale stays at its configured value.
