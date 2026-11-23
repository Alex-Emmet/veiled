package net.methanium.veiled.infrastructure.navigation.path;

record PathAttachmentPolicy(double horizontal, double vertical, double maxCost, int labels, int frontier,
        int initialCandidates, int maximumCandidates, int cumulativeWork) {
    static final PathAttachmentPolicy DEFAULT = new PathAttachmentPolicy(24, 5, 40, 20_000, 40_000, 5, 20, 400_000);

    PathAttachmentPolicy {
        if (!Double.isFinite(horizontal) || horizontal <= 0 || !Double.isFinite(vertical) || vertical <= 0
                || !Double.isFinite(maxCost) || maxCost <= 0 || labels <= 0 || frontier <= 0
                || initialCandidates <= 0 || maximumCandidates < initialCandidates || cumulativeWork <= 0)
            throw new IllegalArgumentException("Invalid path attachment policy");
    }
}
