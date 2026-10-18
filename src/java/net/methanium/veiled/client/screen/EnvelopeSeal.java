package net.methanium.veiled.client.screen;

import net.minecraft.resources.Identifier;

enum EnvelopeSeal {
    DAY_INFO("day_info"), HITMAN("hitman"), HYDRA("hydra"), INITIAL_INFO("initial_info"),
    PROSECUTOR("prosecutor"), ROLES("roles"), SAFE_CLAIMS("safe_claims"),
    SUMMARY("summary"), TEAM("team"), YOUR_ROLE("your_role");

    private final Identifier texture;

    EnvelopeSeal(String name) {
        texture = Identifier.fromNamespaceAndPath("veiled", "textures/gui/sprites/ui/seals/" + name + ".png");
    }

    Identifier texture() { return texture; }
}
