package net.methanium.veiled.client.screen;

public enum LetterKind {
    ROLE(EnvelopeSeal.YOUR_ROLE),
    ROSTER(EnvelopeSeal.ROLES),
    ROLE_INFORMATION(EnvelopeSeal.DAY_INFO),
    HITMAN_CONTRACT(EnvelopeSeal.HITMAN),
    HYDRA(EnvelopeSeal.HYDRA),
    SUMMARY(EnvelopeSeal.SUMMARY),
    AUXILIARY(EnvelopeSeal.ROLES);

    private final EnvelopeSeal seal;

    LetterKind(EnvelopeSeal seal) { this.seal = seal; }

    EnvelopeSeal seal() { return seal; }
}
