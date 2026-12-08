package net.methanium.veiled.client.atmosphere.scene;

import net.minecraft.world.phys.Vec3;

record ActorShadowHistory(long view, Vec3 camera, int opticalEpoch, long terrainGeneration,
        int sourceGeneration, long journalEpoch, long journalRevision) {
    boolean follows(ActorShadowHistory previous) {
        return previous != null && view == previous.view + 1
            && camera.equals(previous.camera) && opticalEpoch == previous.opticalEpoch
            && terrainGeneration == previous.terrainGeneration && sourceGeneration == previous.sourceGeneration
            && journalEpoch == previous.journalEpoch && journalRevision == previous.journalRevision + 1;
    }
}
