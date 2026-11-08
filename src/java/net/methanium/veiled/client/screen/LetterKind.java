package net.methanium.veiled.client.screen;

public enum LetterKind {
    ROLE(EnvelopeSeal.YOUR_ROLE),
    ROSTER(EnvelopeSeal.ROLES),
    RULES(EnvelopeSeal.ROLES),
    RESULT_RULES(EnvelopeSeal.ROLES),
    INITIAL_INFORMATION(EnvelopeSeal.CHEF_INFO),
    ROLE_INFORMATION(EnvelopeSeal.EMPATH_INFO),
    PUBLIC_ANNOUNCEMENTS(EnvelopeSeal.PUBLIC_ANNOUNCEMENTS),
    TEAM_DOSSIER(EnvelopeSeal.TEAM),
    SAFE_CLAIMS(EnvelopeSeal.INSTIGATOR_SAFE_CLAIMS),
    HITMAN_CONTRACT(EnvelopeSeal.HITMAN),
    PROSECUTOR_CONTRACT(EnvelopeSeal.PROSECUTOR_TARGET),
    HYDRA(EnvelopeSeal.HYDRA),
    SUMMARY(EnvelopeSeal.SUMMARY),
    AUXILIARY(EnvelopeSeal.ROLES);

    private final EnvelopeSeal seal;

    LetterKind(EnvelopeSeal seal) { this.seal = seal; }

    EnvelopeSeal seal() { return seal; }
}
