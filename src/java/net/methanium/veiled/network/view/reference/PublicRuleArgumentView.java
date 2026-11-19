package net.methanium.veiled.network.view.reference;

import net.methanium.veiled.network.view.gameplay.*;
import net.methanium.veiled.network.view.gameplay.publicview.*;
import net.methanium.veiled.network.view.gameplay.participant.*;
import net.methanium.veiled.network.view.setup.settings.*;
import net.methanium.veiled.network.view.setup.roster.*;
import net.methanium.veiled.network.view.setup.room.*;
import net.methanium.veiled.network.view.cartography.*;
import net.methanium.veiled.network.view.reference.*;
import net.methanium.veiled.network.view.recap.*;


public record PublicRuleArgumentView(String name, PublicRuleArgumentKind kind, String value) {
    public static PublicRuleArgumentView number(String name, int value) {
        return new PublicRuleArgumentView(name, PublicRuleArgumentKind.NUMBER, Integer.toString(value));
    }
    public static PublicRuleArgumentView role(String name, String value) {
        return new PublicRuleArgumentView(name, PublicRuleArgumentKind.ROLE, value);
    }
    public static PublicRuleArgumentView translation(String name, String value) {
        return new PublicRuleArgumentView(name, PublicRuleArgumentKind.TRANSLATION, value);
    }
}
