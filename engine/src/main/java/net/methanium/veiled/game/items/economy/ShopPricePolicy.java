package net.methanium.veiled.game.items.economy;

import net.methanium.veiled.game.session.random.*;

import java.util.SplittableRandom;
import net.methanium.veiled.game.session.random.RandomDomain;

public sealed interface ShopPricePolicy permits ShopPricePolicy.Fixed, ShopPricePolicy.DailyRange {
    int price(long matchSeed, String productId, int day);

    record Fixed(int amount) implements ShopPricePolicy {
        public Fixed { if (amount < 0) throw new IllegalArgumentException("Negative price"); }
        @Override public int price(long seed, String id, int day) { return amount; }
    }

    record DailyRange(int base, int minimumOffset, int maximumOffset, int step) implements ShopPricePolicy {
        public DailyRange {
            if (base < 0 || step <= 0 || minimumOffset > maximumOffset
                    || (long) base + minimumOffset < 0 || (long) base + maximumOffset > Integer.MAX_VALUE
                    || ((long) maximumOffset - minimumOffset) % step != 0
                    || ((long) maximumOffset - minimumOffset) / step + 1 > Integer.MAX_VALUE) {
                throw new IllegalArgumentException("Invalid daily price range");
            }
        }
        @Override public int price(long matchSeed, String productId, int day) {
            if (day < 0) throw new IllegalArgumentException("Invalid day");
            long seed = RandomDomain.ECONOMY.seed(matchSeed ^ Long.rotateLeft(productId.hashCode(), 23)
                ^ (0x9E3779B97F4A7C15L * day));
            int choices = Math.toIntExact(((long) maximumOffset - minimumOffset) / step + 1);
            return Math.toIntExact((long) base + minimumOffset
                + (long) new SplittableRandom(seed).nextInt(choices) * step);
        }
    }
}
