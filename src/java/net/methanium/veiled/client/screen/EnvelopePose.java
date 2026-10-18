package net.methanium.veiled.client.screen;

final class EnvelopePose {
    private EnvelopePose() {}

    static float restingRotation(String id) {
        return (float) Math.toRadians((Math.floorMod(id.hashCode(), 5) - 2) * 0.5f);
    }

    static LetterPose animated(EnvelopeDockLayout.Placement placed, float progress) {
        String id = placed.model().id();
        float turn = (float) Math.toRadians(Math.floorMod(id.hashCode() >>> 3, 2) == 0 ? 0.8f : -0.8f);
        float lift = Math.min(EnvelopeDockLayout.RAISE, Math.max(0, placed.restingBounds().top() - 2));
        return new LetterPose(-lift * progress, restingRotation(id) + turn * progress);
    }
}
