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
    in {
      devShells.${system}.default = pkgs.mkShell {
        packages = with pkgs; [
          jdk25
          git
          nodejs
          glslang
        ];

        JAVA_HOME = pkgs.jdk25.home;

        LD_LIBRARY_PATH =
          pkgs.lib.makeLibraryPath minecraftLibs;
      };
    };
}
