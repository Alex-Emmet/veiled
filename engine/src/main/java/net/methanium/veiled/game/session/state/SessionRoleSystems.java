package net.methanium.veiled.game.session.state;

final class SessionRoleSystems {
    final net.methanium.veiled.game.content.role.transition.RoleAcquisitionService acquisitions;
    final net.methanium.veiled.game.participant.admin.AdminRoleService adminRoles;
    final net.methanium.veiled.game.content.core.roles.state.SelectedRoleState selectedRoles;
    final net.methanium.veiled.game.knowledge.information.lunatic.LunaticObservationService lunaticObservations;
    final net.methanium.veiled.game.content.role.transition.RoleTransitionService roleTransitions;
    final net.methanium.veiled.game.content.role.apparent.ApparentRoleService apparentRoles;
    final net.methanium.veiled.game.content.role.transition.AbsentGoodRoleReservations absentGoodRoles;

    SessionRoleSystems(GameSession session) {
        acquisitions = new net.methanium.veiled.game.content.role.transition.RoleAcquisitionService(session);
        adminRoles = new net.methanium.veiled.game.participant.admin.AdminRoleService(session, acquisitions);
        selectedRoles = new net.methanium.veiled.game.content.core.roles.state.SelectedRoleState(session);
        lunaticObservations = new net.methanium.veiled.game.knowledge.information.lunatic.LunaticObservationService(session);
        roleTransitions = new net.methanium.veiled.game.content.role.transition.RoleTransitionService(session);
        apparentRoles = new net.methanium.veiled.game.content.role.apparent.ApparentRoleService(session);
        absentGoodRoles = new net.methanium.veiled.game.content.role.transition.AbsentGoodRoleReservations(session);
    }
}
