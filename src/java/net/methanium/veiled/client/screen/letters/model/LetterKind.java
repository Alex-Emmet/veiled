package net.methanium.veiled.client.screen.letters.model;

public enum LetterKind {
    ROLE(EnvelopeSeal.YOUR_ROLE),
    ROSTER(EnvelopeSeal.ROLES),
    RULES(EnvelopeSeal.RULES),
    RESULT_RULES(EnvelopeSeal.RESULT_RULES),
    INITIAL_INFORMATION(EnvelopeSeal.INITIAL_INFORMATION),
    ROLE_INFORMATION(EnvelopeSeal.ROLE_INFORMATION),
    PUBLIC_ANNOUNCEMENTS(EnvelopeSeal.PUBLIC_ANNOUNCEMENTS),
    TEAM_DOSSIER(EnvelopeSeal.TEAM),
    SAFE_CLAIMS(EnvelopeSeal.SAFE_CLAIMS),
    HITMAN_CONTRACT(EnvelopeSeal.HITMAN),
    PROSECUTOR_CONTRACT(EnvelopeSeal.PROSECUTOR_TARGET),
    HYDRA(EnvelopeSeal.HYDRA),
    SUMMARY(EnvelopeSeal.SUMMARY),
    LAST_MATCH(EnvelopeSeal.SUMMARY),
    AUXILIARY(EnvelopeSeal.AUXILIARY);

    private final EnvelopeSeal seal;

    LetterKind(EnvelopeSeal seal) { this.seal = seal; }

    public net.minecraft.resources.Identifier sealTexture() { return seal.texture(); }
}
