package net.methanium.veiled.network.view;

import java.util.UUID;

public record ReadyToken(UUID roomEpoch, long publicRulesRevision, long rosterRevision) {}
