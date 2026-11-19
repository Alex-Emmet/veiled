package net.methanium.veiled.presentation.recap.model;

public record RecapLimits(int maxFragments, int maxFragmentBytes, int maxTotalBytes,
        int maxRows, int maxListEntries, int maxTextDepth) {
    public RecapLimits {
        if (maxFragments <= 0 || maxFragmentBytes <= 0 || maxTotalBytes <= 0
                || maxRows <= 0 || maxListEntries <= 0 || maxTextDepth <= 0)
            throw new IllegalArgumentException("Limits must be positive");
    }
    public int checkedCount(int value, int maximum, String label) {
        if (value < 0 || value > maximum) throw new IllegalArgumentException("Invalid " + label + " count");
        return value;
    }
    public void validateManifest(int fragments, int bytes) {
        if (fragments <= 0 || fragments > maxFragments || bytes <= 0 || bytes > maxTotalBytes)
            throw new IllegalArgumentException("Invalid recap manifest");
        if (((long) bytes + maxFragmentBytes - 1L) / maxFragmentBytes != fragments)
            throw new IllegalArgumentException("Inconsistent fragment count");
    }
    public int expectedFragmentLength(int index, int fragments, int bytes) {
        validateManifest(fragments, bytes);
        if (index < 0 || index >= fragments) throw new IllegalArgumentException("Invalid fragment index");
        return index == fragments - 1 ? bytes - Math.toIntExact((long) index * maxFragmentBytes) : maxFragmentBytes;
    }
}
