package net.methanium.veiled.game.fixtures;

public final class SystemProperties {
    private SystemProperties() {}

    public static void with(String key, String value, Runnable test) {
        String previous = System.getProperty(key);
        System.setProperty(key, value);
        try {
            test.run();
        } finally {
            if (previous == null) System.clearProperty(key);
            else System.setProperty(key, previous);
        }
    }
}
