package net.methanium.veiled.hosting;

import java.io.IOException;
import java.net.URI;
import java.nio.file.*;
import java.util.Properties;
import net.fabricmc.loader.api.FabricLoader;

public record HostingConfiguration(String publicServerAddress, String relayHost, int relayControlPort, int relayDataPort,
        int relayVoicePort, URI catalogueBaseUri, boolean relayTls, boolean allowInsecureCatalogue, AdmissionLimits admissions) {
    private static final AdmissionLimits DEFAULT_ADMISSIONS = new AdmissionLimits(32, 7);

    public record AdmissionLimits(int pendingAuthentications, int activeExternalConnections) {
        public AdmissionLimits {
            if (pendingAuthentications < 1) throw new IllegalArgumentException("pendingAuthentications must be positive");
            if (activeExternalConnections < 1 || activeExternalConnections == Integer.MAX_VALUE) {
                throw new IllegalArgumentException("activeExternalConnections must be positive and leave room for the host slot");
            }
        }

        public int playerSlots() {
            return activeExternalConnections + 1;
        }
    }

    public HostingConfiguration(String publicServerAddress,String relayHost,int relayControlPort,int relayDataPort,int relayVoicePort,URI catalogueBaseUri) {
        this(publicServerAddress,relayHost,relayControlPort,relayDataPort,relayVoicePort,catalogueBaseUri,
            !local(relayHost),false);
    }

    public HostingConfiguration(String publicServerAddress, String relayHost, int relayControlPort, int relayDataPort,
            int relayVoicePort, URI catalogueBaseUri, boolean relayTls, boolean allowInsecureCatalogue) {
        this(publicServerAddress, relayHost, relayControlPort, relayDataPort, relayVoicePort, catalogueBaseUri,
            relayTls, allowInsecureCatalogue, DEFAULT_ADMISSIONS);
    }

    public HostingConfiguration {
        java.util.Objects.requireNonNull(admissions);
        if (publicServerAddress==null || publicServerAddress.isBlank() || relayHost==null
                || relayControlPort<1 || relayControlPort>65535 || relayDataPort<1 || relayDataPort>65535 || relayVoicePort<1 || relayVoicePort>65535) throw new IllegalArgumentException("Invalid hosting configuration");
        if (catalogueBaseUri!=null && (!("http".equals(catalogueBaseUri.getScheme()) || "https".equals(catalogueBaseUri.getScheme())) || catalogueBaseUri.getHost()==null
                || catalogueBaseUri.getUserInfo()!=null || catalogueBaseUri.getQuery()!=null || catalogueBaseUri.getFragment()!=null
                 || !"/".equals(catalogueBaseUri.getPath()))) throw new IllegalArgumentException("Catalogue must be an HTTP or HTTPS origin ending in /");
        if(catalogueBaseUri!=null && catalogueBaseUri.getScheme().equals("http") && !local(catalogueBaseUri.getHost()) && !allowInsecureCatalogue)
            throw new IllegalArgumentException("Remote HTTP catalogue requires migration to an explicitly configured HTTPS origin, or allowInsecureCatalogue=true for a trusted network");
    }
    private static boolean local(String host){return "localhost".equals(host)||"127.0.0.1".equals(host)||"::1".equals(host)||"[::1]".equals(host);}
    public boolean relayConfigured() { return !relayHost.isBlank(); }
    public static HostingConfiguration load() {
        return load(FabricLoader.getInstance().getConfigDir().resolve("veiled/hosting.properties"));
    }

    static HostingConfiguration load(Path file) {
        Properties values=new Properties();
        values.setProperty("publicServerAddress","veiled.methanium.net"); values.setProperty("relayHost","methanium.net");
        values.setProperty("relayControlPort","25571"); values.setProperty("relayDataPort","25572"); values.setProperty("relayVoicePort","25573");
        values.setProperty("catalogueBaseUri","https://methanium.net/");
        values.setProperty("relayTransport","tls");values.setProperty("allowInsecureCatalogue","false");
        values.setProperty("pendingAuthentications", Integer.toString(DEFAULT_ADMISSIONS.pendingAuthentications()));
        values.setProperty("activeExternalConnections", Integer.toString(DEFAULT_ADMISSIONS.activeExternalConnections()));
        try {
            if (Files.exists(file)) try (var reader=Files.newBufferedReader(file)) { values.load(reader); }
            else { Files.createDirectories(file.getParent()); try (var writer=Files.newBufferedWriter(file,StandardOpenOption.CREATE_NEW)) { values.store(writer,"Veiled public and private services"); } }
            String catalogue=values.getProperty("catalogueBaseUri");
            String transport=values.getProperty("relayTransport");
            if(!java.util.Set.of("tls","trusted_network").contains(transport))throw new IllegalArgumentException("relayTransport must be tls or trusted_network");
            return new HostingConfiguration(values.getProperty("publicServerAddress"),values.getProperty("relayHost"),Integer.parseInt(values.getProperty("relayControlPort")),
                Integer.parseInt(values.getProperty("relayDataPort")),Integer.parseInt(values.getProperty("relayVoicePort")),catalogue.isBlank()?null:URI.create(catalogue),
                transport.equals("tls"),Boolean.parseBoolean(values.getProperty("allowInsecureCatalogue")),
                new AdmissionLimits(Integer.parseInt(values.getProperty("pendingAuthentications")),
                    Integer.parseInt(values.getProperty("activeExternalConnections"))));
        } catch (IOException | IllegalArgumentException failure) { throw new IllegalStateException("Cannot load private hosting configuration",failure); }
    }
}
