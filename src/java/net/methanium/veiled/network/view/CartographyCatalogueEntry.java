package net.methanium.veiled.network.view;

public record CartographyCatalogueEntry(String id, String mapId, String displayName, CartographyDocumentKey document,
        boolean packageAvailable, boolean compatible, boolean selected, boolean maySelect) {}
