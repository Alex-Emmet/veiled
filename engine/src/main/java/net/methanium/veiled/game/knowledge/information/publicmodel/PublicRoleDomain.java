package net.methanium.veiled.game.knowledge.information.publicmodel;

import java.util.List;
import java.util.Set;
import net.methanium.veiled.game.content.ContentCatalog;
import net.methanium.veiled.game.content.role.roster.model.RosterConfiguration;

public final class PublicRoleDomain {
    private final List<String> orderedIds;
    private final Set<String> membership;

    private PublicRoleDomain(List<String> orderedIds) {
        this.orderedIds = List.copyOf(orderedIds);
        this.membership = Set.copyOf(orderedIds);
    }

    public static PublicRoleDomain capture(ContentCatalog content, RosterConfiguration configuration) {
        return new PublicRoleDomain(CandidateRoles.ids(content, configuration));
    }

    public List<String> orderedIds() { return orderedIds; }
    public Set<String> membership() { return membership; }
}
