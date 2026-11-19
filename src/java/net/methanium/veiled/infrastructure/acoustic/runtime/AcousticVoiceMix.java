package net.methanium.veiled.infrastructure.acoustic.runtime;

public record AcousticVoiceMix(int sourceCost, int sourceLimit, int targetCost, int clearCost,
        int outerCost, double farLowPassAlpha, double progress) {
    public AcousticVoiceMix {
        if (sourceCost < -1 || sourceCost > 256 || sourceLimit < 0 || sourceLimit > 256 || targetCost < -1 || targetCost > 256 || clearCost < 0 || outerCost <= clearCost
                || outerCost > 256 || !Double.isFinite(farLowPassAlpha) || farLowPassAlpha <= 0
                || farLowPassAlpha > 1 || !Double.isFinite(progress) || progress < 0 || progress > 1)
            throw new IllegalArgumentException("Invalid voice transition");
    }

    public double sourceGain() {
        return sourceCost < 0 || sourceCost >= sourceLimit || progress >= 1 ? 0
            : (1 - progress) * (1 - (double) sourceCost / sourceLimit);
    }

    public double targetGain() {
        if (targetCost < 0 || targetCost >= outerCost) return 0;
        return progress * (targetCost <= clearCost ? 1 : (double) (outerCost - targetCost) / (outerCost - clearCost));
    }

    public double gain() { return sourceGain() + targetGain(); }

    public double lowPassAlpha() {
        if (targetCost < 0 || targetCost <= clearCost) return 1;
        double distance = Math.clamp((double) (targetCost - clearCost) / (outerCost - clearCost), 0, 1);
        return 1 - progress * distance * (1 - farLowPassAlpha);
    }
}
