package net.methanium.veiled.client.hosting.minecraft;

import net.methanium.veiled.infrastructure.world.storage.DurableFiles;
import net.methanium.veiled.infrastructure.world.storage.FileTreeOps;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.infrastructure.world.*;
import net.minecraft.world.level.storage.LevelStorageSource;

/** Only manifests and matching markers created by this launcher authorize deletion. */
final class ManagedTransportSaveLease {
    private record Manifest(int schema,UUID session,String save,UUID marker) {}
    private final Path root,manifest;
    private final Manifest identity;
    private ManagedTransportSaveLease(Path root,Path manifest,Manifest identity){this.root=root;this.manifest=manifest;this.identity=identity;}

    static ManagedTransportSaveLease create(Path root,Path manifests,UUID session) throws IOException {
        root=root.toAbsolutePath().normalize();
        var identity=new Manifest(1,session,"veiled-host-"+session,UUID.randomUUID());
        Files.createDirectories(manifests);
        Path save=root.resolve(identity.save());
        if(Files.isSymbolicLink(root))throw new IOException("Unsafe transport save root");
        Files.createDirectory(save);
        Path manifest=manifests.resolve(session+".json");
        Files.writeString(save.resolve(".veiled-transport-owner"),identity.marker().toString(),StandardOpenOption.CREATE_NEW);
        DurableFiles.forceFile(save.resolve(".veiled-transport-owner"));DurableFiles.forceDirectory(save);
        Path temporary=Files.createTempFile(manifests,".transport-",".part");
        try{Files.writeString(temporary,StrictJson.GSON.toJson(identity));DurableFiles.replace(temporary,manifest);}
        finally{Files.deleteIfExists(temporary);}
        return new ManagedTransportSaveLease(root,manifest,identity);
    }

    static void recover(LevelStorageSource storage,Path manifests) throws IOException {
        if(!Files.isDirectory(manifests))return;
        try(var files=Files.list(manifests)){
            for(var file:files.filter(p -> p.getFileName().toString().matches("[a-f0-9-]{36}\\.json")).limit(32).toList()) {
                var object=StrictJson.read(file,1024);
                if(!object.keySet().equals(Set.of("schema","session","save","marker")))throw new IOException("Invalid transport save manifest");
                Manifest identity;
                try{identity=StrictJson.GSON.fromJson(object,Manifest.class);}
                catch(RuntimeException invalid){throw new IOException("Invalid transport save identity",invalid);}
                if(identity.schema()!=1 || !identity.save().equals("veiled-host-"+identity.session())
                    || !file.getFileName().toString().equals(identity.session()+".json"))throw new IOException("Invalid transport save ownership");
                new ManagedTransportSaveLease(storage.getBaseDir().toAbsolutePath().normalize(),file,identity).cleanup(storage);
            }
        }
    }

    void cleanup(LevelStorageSource storage) throws IOException {
        if(!storage.getBaseDir().toAbsolutePath().normalize().equals(root))throw new IOException("Transport save root changed");
        Path save=root.resolve(identity.save()),marker=save.resolve(".veiled-transport-owner");
        if(!Files.exists(save,LinkOption.NOFOLLOW_LINKS)){Files.deleteIfExists(manifest);return;}
        if(Files.isSymbolicLink(root) || Files.isSymbolicLink(save) || !Files.isRegularFile(marker,LinkOption.NOFOLLOW_LINKS)
            || Files.size(marker)>64 || !Files.readString(marker).equals(identity.marker().toString()))throw new IOException("Transport save marker mismatch");
        // SERVER_STOPPED alone is insufficient. LevelStorageAccess acquires vanilla's exclusive lock.
        try(var access=storage.createAccess(identity.save())) {
            try(var entries=Files.walk(save)){
                if(entries.anyMatch(Files::isSymbolicLink))throw new IOException("Symlink in managed transport save");
            }
            // Keep ownership evidence until all large/possibly locked children have been removed.
            try(var children=Files.list(save)){
                for(var child:children.filter(p -> !p.equals(marker) && !p.getFileName().toString().equals("session.lock")).toList())FileTreeOps.deleteTree(child);
            }
            access.deleteLevel();
        }
        Files.deleteIfExists(manifest);DurableFiles.forceDirectory(manifest.getParent());
    }
}
