package net.methanium.veiled.game.content.role.roster.model;

import java.util.Set;

public record RosterIssueSubject(Set<String> roleIds) {
    public RosterIssueSubject { roleIds = Set.copyOf(roleIds); }
    public static RosterIssueSubject configuration() { return new RosterIssueSubject(Set.of()); }
    public static RosterIssueSubject role(String roleId) { return new RosterIssueSubject(Set.of(roleId)); }
}
