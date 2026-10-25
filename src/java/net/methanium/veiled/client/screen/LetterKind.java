package net.methanium.veiled.client.screen;

public enum LetterKind {
    ROLE(EnvelopeSeal.YOUR_ROLE),
    ROSTER(EnvelopeSeal.ROLES),
    INITIAL_INFORMATION(EnvelopeSeal.INITIAL_INFO),
    ROLE_INFORMATION(EnvelopeSeal.DAY_INFO),
    PUBLIC_ANNOUNCEMENTS(EnvelopeSeal.DAY_INFO),
    TEAM_DOSSIER(EnvelopeSeal.TEAM),
    SAFE_CLAIMS(EnvelopeSeal.SAFE_CLAIMS),
    HITMAN_CONTRACT(EnvelopeSeal.HITMAN),
    PROSECUTOR_CONTRACT(EnvelopeSeal.PROSECUTOR),
    HYDRA(EnvelopeSeal.HYDRA),
    SUMMARY(EnvelopeSeal.SUMMARY),
    AUXILIARY(EnvelopeSeal.ROLES);

    private final EnvelopeSeal seal;

    LetterKind(EnvelopeSeal seal) { this.seal = seal; }

    EnvelopeSeal seal() { return seal; }
}
