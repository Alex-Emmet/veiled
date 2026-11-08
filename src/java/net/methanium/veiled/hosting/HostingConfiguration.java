package net.methanium.veiled.hosting;

import java.io.IOException;
import java.net.URI;
import java.nio.file.*;
import java.util.Properties;
import net.fabricmc.loader.api.FabricLoader;

public record HostingConfiguration(String publicServerAddress, String relayHost, int relayControlPort, int relayDataPort,
        int relayVoicePort, URI catalogueBaseUri) {
    public HostingConfiguration {
        if (publicServerAddress==null || publicServerAddress.isBlank() || relayHost==null
                || relayControlPort<1 || relayControlPort>65535 || relayDataPort<1 || relayDataPort>65535 || relayVoicePort<1 || relayVoicePort>65535) throw new IllegalArgumentException("Invalid hosting configuration");
        if (catalogueBaseUri!=null && (!("http".equals(catalogueBaseUri.getScheme()) || "https".equals(catalogueBaseUri.getScheme())) || catalogueBaseUri.getHost()==null
                || catalogueBaseUri.getUserInfo()!=null || catalogueBaseUri.getQuery()!=null || catalogueBaseUri.getFragment()!=null
                || !"/".equals(catalogueBaseUri.getPath()))) throw new IllegalArgumentException("Catalogue must be an HTTP or HTTPS origin ending in /");
    }
    public boolean relayConfigured() { return !relayHost.isBlank(); }
    public static HostingConfiguration load() {
        Path file=FabricLoader.getInstance().getConfigDir().resolve("veiled/hosting.properties");
        Properties values=new Properties();
        values.setProperty("publicServerAddress","veiled.methanium.net"); values.setProperty("relayHost","methanium.net");
        values.setProperty("relayControlPort","25571"); values.setProperty("relayDataPort","25572"); values.setProperty("relayVoicePort","25573");
        values.setProperty("catalogueBaseUri","http://methanium.net:25570/");
        try {
            if (Files.exists(file)) try (var reader=Files.newBufferedReader(file)) { values.load(reader); }
            else { Files.createDirectories(file.getParent()); try (var writer=Files.newBufferedWriter(file,StandardOpenOption.CREATE_NEW)) { values.store(writer,"Veiled public and private services"); } }
            String catalogue=values.getProperty("catalogueBaseUri");
            return new HostingConfiguration(values.getProperty("publicServerAddress"),values.getProperty("relayHost"),Integer.parseInt(values.getProperty("relayControlPort")),
                Integer.parseInt(values.getProperty("relayDataPort")),Integer.parseInt(values.getProperty("relayVoicePort")),catalogue.isBlank()?null:URI.create(catalogue));
        } catch (IOException | IllegalArgumentException failure) { throw new IllegalStateException("Cannot load private hosting configuration",failure); }
    }
}
