public final class ReflectionCodecCheck {
    public static void main(String[] args) {
        int flags = Integer.parseInt(args[0]);
        for (int value = 0; value <= flags; value++) {
            if (Float.float16ToFloat(Float.floatToFloat16(value)) != value) {
                throw new AssertionError("Raw flags do not survive FP16: " + value);
            }
        }

        int guide = Integer.parseInt(args[1]);
        for (int value = 0; value <= guide; value++) {
            if ((int) (float) value != value) {
                throw new AssertionError("Guide bits do not survive FP32: " + value);
            }
        }

        int dependencies = Integer.parseInt(args[2]);
        int bits = Integer.parseInt(args[3]);
        int axisMask = (1 << bits) - 1;
        for (int value = 0; value <= dependencies; value++) {
            int stored = (int) (float) value;
            int x = stored & axisMask;
            int y = (stored >> bits) & axisMask;
            int z = (stored >> (2 * bits)) & axisMask;
            if ((x | (y << bits) | (z << (2 * bits))) != value) {
                throw new AssertionError("Dependency cell does not survive FP32: " + value);
            }
        }
    }
}
