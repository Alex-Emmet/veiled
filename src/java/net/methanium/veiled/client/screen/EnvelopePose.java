package net.methanium.veiled.client.screen;

final class EnvelopePose {
    private EnvelopePose() {}

    static float restingRotation(String id) {
        return (float) Math.toRadians((Math.floorMod(id.hashCode(), 5) - 2) * 0.5f);
    }

    static LetterPose animated(EnvelopeDockLayout.Placement placed, float progress) {
        String id = placed.model().id();
        float direction = Math.floorMod(id.hashCode() >>> 3, 2) == 0 ? 1.0f : -1.0f;
        float wiggle = (float) Math.sin(progress * Math.PI * 3) * (1 - progress) * 6.0f;
        float turn = (float) Math.toRadians(direction * (3.2f * progress + wiggle));
        float lift = Math.min(EnvelopeDockLayout.RAISE, Math.max(0, placed.restingBounds().top() - 2));
        return new LetterPose(-lift * progress, restingRotation(id) + turn);
    }
}
