package net.methanium.veiled.client.discord;

import java.util.UUID;

record LastMatchPresence(UUID matchId, String role, String team, String winningTeam) {}
