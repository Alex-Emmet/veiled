package net.methanium.veiled.client.editor;

import net.methanium.veiled.client.*;

import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;

public final class EditorMarkerStyle {
    private EditorMarkerStyle() {}

    public static ParticleOptions particle(EditorMarkerKind kind) {
        return switch (kind) {
            case HOUSE -> ParticleTypes.HAPPY_VILLAGER;
            case SEAT -> ParticleTypes.END_ROD;
            case EXECUTION -> ParticleTypes.FLAME;
            case DAY -> ParticleTypes.SOUL_FIRE_FLAME;
            case MEETING -> ParticleTypes.END_ROD;
            case PLAY_AREA -> ParticleTypes.WAX_ON;
            case WARNING -> ParticleTypes.WAX_OFF;
            case INVALID -> ParticleTypes.CRIT;
        };
    }

    public static int textColor(EditorMarkerKind kind) {
        return switch (kind) {
            case HOUSE -> 0x55FF55;
            case SEAT -> 0x55FFFF;
            case EXECUTION -> 0xFF5555;
            case DAY -> 0xFFFF55;
            case MEETING -> 0xBB88FF;
            case PLAY_AREA -> 0xFFFFFF;
            case WARNING -> 0xFFAA00;
            case INVALID -> 0xFF3333;
        };
    }
}
