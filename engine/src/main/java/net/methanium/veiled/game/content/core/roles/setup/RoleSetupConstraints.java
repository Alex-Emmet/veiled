package net.methanium.veiled.game.content.core.roles.setup;

public final class RoleSetupConstraints {
    private RoleSetupConstraints() {}

    public static net.methanium.veiled.game.content.role.setup.RoleSetupConstraint lookoutRolePool() {
        return context -> {
            var roles = context.configuration().possibleRoleIds().stream().map(context.content()::role).toList();
            boolean good = roles.stream().anyMatch(role -> role.team() == net.methanium.veiled.game.content.role.definition.Team.GOOD);
            boolean bad = roles.stream().anyMatch(role -> role.team() == net.methanium.veiled.game.content.role.definition.Team.BAD);
            return roles.size() >= 3 && good && bad ? java.util.Optional.empty()
                : java.util.Optional.of("Lookout requires at least three possible roles including Good and Bad.");
        };
    }}
