package net.methanium.veiled.presentation.text;

public final class InformationText {
    private InformationText() {}

    public static String chambermaidCount(int count) {
        return switch (count) {
            case 0 -> "none";
            case 1 -> "one";
            case 2 -> "both";
            default -> throw new IllegalArgumentException("Invalid Chambermaid count");
        };
    }
}
