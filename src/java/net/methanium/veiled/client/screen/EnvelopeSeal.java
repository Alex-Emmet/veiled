package net.methanium.veiled.client.screen;

import net.minecraft.resources.Identifier;

enum EnvelopeSeal {
    EMPATH_INFO("empath_info"), HITMAN("hitman"), HYDRA("hydra"), CHEF_INFO("chef_info"),
    PROSECUTOR_TARGET("prosecutor_target"), ROLES("roles"), INSTIGATOR_SAFE_CLAIMS("instigator_safe_claims"),
    SUMMARY("summary"), TEAM("team"), YOUR_ROLE("your_role"),
    PUBLIC_ANNOUNCEMENTS("public_announcements");

    private final Identifier texture;

    EnvelopeSeal(String name) {
        texture = Identifier.fromNamespaceAndPath("veiled", "textures/gui/sprites/ui/seals/" + name + ".png");
    }

    Identifier texture() { return texture; }
}
