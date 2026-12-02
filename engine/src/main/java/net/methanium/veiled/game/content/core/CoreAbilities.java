package net.methanium.veiled.game.content.core;

import net.methanium.veiled.game.content.core.abilities.information.RoleHistoryInformation;
import net.methanium.veiled.game.content.core.abilities.action.TribunalAttackAbilities;
import net.methanium.veiled.game.content.core.abilities.action.RoleControlAbilities;
import net.methanium.veiled.game.content.core.abilities.event.RoleLifecycleEvents;

import net.methanium.veiled.game.content.core.abilities.action.PotentialManAbilities;

import net.methanium.veiled.game.content.core.abilities.action.ExorcistAbilities;
import net.methanium.veiled.game.content.core.abilities.action.RevivalAbilities;
import net.methanium.veiled.game.content.core.abilities.event.DeathChoiceAbilities;
import net.methanium.veiled.game.content.core.abilities.event.MastermindEvents;

import net.methanium.veiled.game.content.core.abilities.information.StartingRoleInformation;
import net.methanium.veiled.game.content.core.abilities.information.NightRoleInformation;
import net.methanium.veiled.game.content.core.abilities.information.SnitchInformation;

import net.methanium.veiled.game.content.core.abilities.action.RegistrationIdentityAbilities;
import net.methanium.veiled.game.content.core.abilities.event.RegistrationIdentityEvents;
import net.methanium.veiled.game.content.core.abilities.action.NightDeferralAbilities;
import net.methanium.veiled.game.content.core.abilities.information.HostageIdentityInformation;
import net.methanium.veiled.game.content.core.abilities.action.HostageAbilities;
import net.methanium.veiled.game.content.core.abilities.action.HarbingerAbilities;

import net.methanium.veiled.game.content.core.abilities.event.TwinAndIdentityAbilities;
import net.methanium.veiled.game.content.core.abilities.action.MeetingControlAbilities;
import net.methanium.veiled.game.content.core.abilities.information.HistoryInvestigationAbilities;
import net.methanium.veiled.game.content.core.abilities.action.ConditionalAttackAbilities;
import net.methanium.veiled.game.content.core.abilities.information.SeatingDeathInformation;

import net.methanium.veiled.game.content.core.abilities.action.InstigatorAttackAbilities;
import net.methanium.veiled.game.content.core.abilities.action.SourceLifeAbilities;
import net.methanium.veiled.game.content.core.abilities.event.NominationExecutionAbilities;
import net.methanium.veiled.game.content.core.abilities.information.ProvocateurInformation;

import net.methanium.veiled.game.content.core.abilities.action.ProtectionAbilities;
import net.methanium.veiled.game.content.core.abilities.action.StatusSelectionAbilities;
import net.methanium.veiled.game.content.core.abilities.event.ExecutionDeathAbilities;
import net.methanium.veiled.game.content.core.abilities.event.HostessProtection;
import net.methanium.veiled.game.content.core.abilities.information.LookoutInformation;

public final class CoreAbilities {
    private static boolean initialized;

    private CoreAbilities() {}

    public static void initialize() {
        if (initialized) return;
        initialized = true;
        CoreInformationAbilities.startInformation();
        CoreInformationAbilities.nightlyInformation();
        CoreActionAbilities.nightlyEvents();
        CoreActionAbilities.dayActions();
        CoreActionAbilities.nightActions();
        CoreEventAbilities.eventAbilities();
        StartingRoleInformation.registerSteward();
        StartingRoleInformation.registerKnight();
        StartingRoleInformation.registerNoble();
        StartingRoleInformation.registerShugenja();
        NightRoleInformation.registerSeamstress();
        NightRoleInformation.registerChambermaid();
        NightRoleInformation.registerNightwatchman();
        SnitchInformation.registerSnitch();
        ExorcistAbilities.registerExorcist();
        RevivalAbilities.registerProfessor();
        DeathChoiceAbilities.registerFarmer();
        DeathChoiceAbilities.registerKlutz();
        MastermindEvents.register();
        InstigatorAttackAbilities.registerFangGu();
        HostessProtection.register();
        ProtectionAbilities.registerTaster();
        ProtectionAbilities.registerInnkeeper();
        ExecutionDeathAbilities.registerMourner();
        ExecutionDeathAbilities.registerBeloved();
        ProtectionAbilities.registerBodyguard();
        ProtectionAbilities.registerPardoner();
        StatusSelectionAbilities.registerFearmonger();
        ExecutionDeathAbilities.registerFearmonger();
        ExecutionDeathAbilities.registerGoblin();
        StatusSelectionAbilities.registerAdder();
        LookoutInformation.registerLookout();
        InstigatorAttackAbilities.registerHitman();
        InstigatorAttackAbilities.registerHunter();
        SourceLifeAbilities.registerDevourer();
        InstigatorAttackAbilities.registerScythe();
        SourceLifeAbilities.registerPlaguebearer();
        NominationExecutionAbilities.registerHeretic();
        ProvocateurInformation.registerProvocateur();
        SourceLifeAbilities.registerTurncoat();
        NominationExecutionAbilities.registerProsecutor();
        NominationExecutionAbilities.registerHitmanProgress();
        SourceLifeAbilities.registerPlagueSpread();
        NominationExecutionAbilities.registerMartyr();
        NominationExecutionAbilities.registerDemagogue();
        SeatingDeathInformation.register();
        ConditionalAttackAbilities.registerReaper();
        RegistrationIdentityAbilities.registerForger();
        RegistrationIdentityAbilities.registerMimicAttack();
        RegistrationIdentityEvents.registerMimicDisguise();
        NightDeferralAbilities.registerIceWitch();
        HostageIdentityInformation.registerHostage();
        HostageAbilities.registerHostage();
        HarbingerAbilities.registerMark();
        HarbingerAbilities.registerAttack();
        PotentialManAbilities.initialize();
        TwinAndIdentityAbilities.registerTwinPair();
        TwinAndIdentityAbilities.registerTwinExecution();
        TwinAndIdentityAbilities.registerGoonSlot();
        MeetingControlAbilities.registerCensor();
        MeetingControlAbilities.registerBallotThief();
        HistoryInvestigationAbilities.registerAuditor();
        HistoryInvestigationAbilities.registerApothecary();
        HistoryInvestigationAbilities.registerInfiltrator();
        ConditionalAttackAbilities.registerHeadsman();
        RoleHistoryInformation.register();
        TribunalAttackAbilities.register();
        RoleControlAbilities.register();
        RoleLifecycleEvents.register();
        CoreSupplementalRoles.abilities();
        CoreRoleCapabilities.initialize();
    }
}
