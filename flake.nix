{
  description = "Fabric mod development environment";

  inputs.nixpkgs.url = "github:NixOS/nixpkgs/nixos-26.05";

  outputs = { nixpkgs, ... }:
    let
      system = "x86_64-linux";
      pkgs = import nixpkgs { inherit system; };

      minecraftLibs = with pkgs; [
        libGL
        vulkan-loader
        udev
        glfw3-minecraft
        openal
        libpulseaudio
        flite
        (lib.getLib stdenv.cc.cc)
      ];

      shell = {
        packages = with pkgs; [
          jdk25
          git
          nodejs
          glslang
        ];

        JAVA_HOME = pkgs.jdk25.home;

        VEILED_DEV_MESA = pkgs.mesa;

        LD_LIBRARY_PATH =
          pkgs.lib.makeLibraryPath minecraftLibs;
      };
    in {
      devShells.${system} = {
        default = pkgs.mkShell shell;

        # Runs the client without a display. The host's graphics drivers may need a newer glibc than this shell has.
        capture = pkgs.mkShell (shell // {
          packages = shell.packages ++ [ pkgs.weston pkgs.ffmpeg ];

          VEILED_GRAPHICS_DRIVERS = shell.VEILED_DEV_MESA;
        });
      };
    };
}
