package net.methanium.veiled.client.screen.letters.model;

import net.minecraft.resources.Identifier;

enum EnvelopeSeal {
    EMPATH_INFO("empath_info"), HITMAN("hitman"), HYDRA("hydra"), CHEF_INFO("chef_info"),
    PROSECUTOR_TARGET("prosecutor_target"), ROLES("roles"), INSTIGATOR_SAFE_CLAIMS("instigator_safe_claims"),
    SUMMARY("summary"), TEAM("team"), YOUR_ROLE("your_role"),
    PUBLIC_ANNOUNCEMENTS("public_announcements"), RULES("rules"), RESULT_RULES("result_rules"),
    INITIAL_INFORMATION("initial_information"), ROLE_INFORMATION("role_information"),
    SAFE_CLAIMS("safe_claims"), AUXILIARY("auxiliary");

    private final Identifier texture;

    EnvelopeSeal(String name) {
        texture = Identifier.fromNamespaceAndPath("veiled", "textures/gui/sprites/ui/seals/" + name + ".png");
    }

    Identifier texture() { return texture; }
}
