package net.methanium.veiled.server.lobby.codec;

import com.google.gson.JsonObject;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Set;

record LobbyMapGameDefaults(long morningTicks, long freeDayTicks, long meetingPositioningTicks, long meetingTicks,
        long postNominationMinimumTicks, long nominationReturnToSeatsTicks, long returnHomeTicks, long nightMinimumTicks,
        long positionCorrectionGraceTicks, long gameEndTicks, long nominationDelayTicks, long executionPositioningTicks,
        long executionIntervalTicks, long triggeredPromptTimeoutTicks, long eventSplashTicks, long votingPopupTicks,
        long voterTurnMinTicks, long voterTurnMaxTicks, long voterTurnStepTicks, int configuredExecutionSlots,
        int deadYesVoteLimit, int maxNominationsByPlayer, int maxNominationsOfPlayer, int maxEarlyEndCallsByPlayer,
        long earlyEndVoteTicks, double defenderVoiceGain, LocatorBar locatorBarMode,
        Map<String, String> roleRules, Economy economy, EndTiming matchEnd,
        EndAudio matchEndAudio) {
    private enum LocatorBar { OFF, DOTS, HEADS }

    private enum HistoricalItemKind {
        NOTEBOOK, TORN_PAGE, SEAL, LETTER, CONTRACT, LAST_WILL, DOCUMENT_FOLDER, CAMERA, FILM_BW, FILM_COLOR,
        LENS, FLASHBULB, CASSETTE, PHOTOGRAPH, CROWBAR, LOCKPICK, FINGERPRINT_POWDER, LANTERN, CAMERA_CASE, GRIMOIRE
    }

    private record EndTiming(long resultHoldTicks, long titleLeadTicks, long entryGapTicks, long finalHoldTicks) {
        EndTiming {
            if (resultHoldTicks < 0 || titleLeadTicks < 0 || entryGapTicks < 0 || finalHoldTicks < 0) {
                throw new IllegalArgumentException("Invalid historical match-end timing");
            }
        }
    }

    private record EndAudio(int clearCost, int outerCost, double farLowPassAlpha) {
        EndAudio {
            if (clearCost < 0 || outerCost <= clearCost || outerCost > 256 || !Double.isFinite(farLowPassAlpha)
                    || farLowPassAlpha <= 0 || farLowPassAlpha > 1) {
                throw new IllegalArgumentException("Invalid historical match-end audio");
            }
        }
    }

    private record Economy(int startingCoins, Income income, Catalog catalog, int maximumPendingOrders,
            Map<String, Product> products) {
        Economy {
            if (startingCoins < 0 || maximumPendingOrders < 1 || income == null || catalog == null
                    || products == null || products.isEmpty()) {
                throw new IllegalArgumentException("Invalid historical economy");
            }
            for (var entry : products.entrySet()) {
                var product = entry.getValue();
                if (!entry.getKey().equals(product.id())
                        || !product.alwaysOffered() && !catalog.groupWeights().containsKey(product.offerGroup())) {
                    throw new IllegalArgumentException("Invalid historical product: " + entry.getKey());
                }
            }
        }
    }

    private record Income(int minimumDailyIncome, List<Integer> supplements, List<Integer> normalWeights,
            List<Integer> bonusWeights) {
        Income {
            if (minimumDailyIncome < 0 || supplements.isEmpty() || supplements.size() != normalWeights.size()
                    || supplements.size() != bonusWeights.size() || supplements.stream().anyMatch(value -> value < 0)
                    || !validWeights(normalWeights) || !validWeights(bonusWeights)
                    || (long) minimumDailyIncome + supplements.stream().mapToInt(Integer::intValue).max().orElseThrow()
                        > Integer.MAX_VALUE) {
                throw new IllegalArgumentException("Invalid historical income");
            }
        }

        private static boolean validWeights(List<Integer> weights) {
            return weights.stream().allMatch(weight -> weight > 0)
                && weights.stream().mapToLong(Integer::longValue).sum() <= Integer.MAX_VALUE;
        }
    }

    private record Catalog(int specialistGroupCount, Map<String, Integer> groupWeights) {
        Catalog {
            if (specialistGroupCount < 0 || groupWeights.entrySet().stream()
                    .anyMatch(entry -> entry.getKey().isBlank() || entry.getValue() < 1)
                    || groupWeights.values().stream().mapToLong(Integer::longValue).sum() > Integer.MAX_VALUE) {
                throw new IllegalArgumentException("Invalid historical shop catalog");
            }
        }
    }

    private record Product(String id, String definitionId, String kind, Price pricePolicy, Stock stockPolicy,
            String offerGroup, boolean alwaysOffered, int variantWeight, int maxPerBuyerPerDay) {
        Product {
            if (id == null || id.isBlank() || definitionId == null || definitionId.isBlank() || kind == null
                    || pricePolicy == null || stockPolicy == null || offerGroup == null || offerGroup.isBlank()
                    || variantWeight < 1 || maxPerBuyerPerDay < 1) {
                throw new IllegalArgumentException("Invalid historical shop product");
            }
        }
    }

    private record Price(String type, Integer amount, Integer base, Integer minimumOffset, Integer maximumOffset,
            Integer step) {}

    private record Stock(int baseInitial, int extraPerPlayerBlock, int playersPerBlock, int maximumStock,
            int minimumRestock, int maximumRestock, int restockEveryDays) {
        Stock {
            if (baseInitial < 0 || extraPerPlayerBlock < 0 || playersPerBlock < 1 || maximumStock < baseInitial
                    || minimumRestock < 0 || maximumRestock < minimumRestock || restockEveryDays < 1) {
                throw new IllegalArgumentException("Invalid historical stock policy");
            }
        }
    }

    private static final Set<String> FIELDS = Set.of("morningTicks", "freeDayTicks", "meetingPositioningTicks",
        "meetingTicks", "postNominationMinimumTicks", "nominationReturnToSeatsTicks", "voterTurnMinTicks",
        "voterTurnMaxTicks", "voterTurnStepTicks", "returnHomeTicks", "nightMinimumTicks", "positionCorrectionGraceTicks",
        "configuredExecutionSlots", "deadYesVoteLimit", "gameEndTicks", "nominationDelayTicks",
        "executionPositioningTicks", "executionIntervalTicks", "triggeredPromptTimeoutTicks", "eventSplashTicks",
        "votingPopupTicks", "maxNominationsByPlayer", "maxNominationsOfPlayer", "maxEarlyEndCallsByPlayer",
        "earlyEndVoteTicks", "defenderVoiceGain", "locatorBarMode", "roleRules", "economy", "matchEnd", "matchEndAudio");
    private static final Set<String> FIXED = Set.of("amount");
    private static final Set<String> RANGE = Set.of("base", "minimumOffset", "maximumOffset", "step");

    static JsonObject normalize(JsonObject definition, boolean historical) throws IOException {
        var copy = definition.deepCopy();
        var defaults = copy.getAsJsonObject("gameDefaults");
        if (!defaults.keySet().equals(FIELDS) || FIELDS.stream().anyMatch(key -> defaults.get(key).isJsonNull())) {
            throw new IOException("Invalid lobby match configuration fields");
        }
        var products = defaults.getAsJsonObject("economy").getAsJsonObject("products");
        for (var product : products.entrySet()) {
            var fields = product.getValue().getAsJsonObject();
            String kind = LobbyReleaseFields.string(fields, "kind");
            if (!supportedKind(kind, historical)) throw new IOException("Unsupported lobby shop item kind: " + kind);

            var policy = fields.getAsJsonObject("pricePolicy");
            if (policy.keySet().equals(FIXED)) policy.addProperty("type", "fixed");
            if (policy.keySet().equals(RANGE)) policy.addProperty("type", "daily_range");
            var type = policy.get("type");
            if (type == null || !type.isJsonPrimitive() || !type.getAsJsonPrimitive().isString()) {
                throw new IOException("Invalid historical shop price type");
            }
            switch (type.getAsString()) {
                case "fixed" -> {
                    if (!policy.keySet().equals(Set.of("type", "amount")) || integer(policy, "amount") < 0) {
                        throw new IOException("Invalid historical fixed price");
                    }
                }
                case "daily_range" -> validateRange(policy);
                default -> throw new IOException("Unsupported historical shop price type");
            }
        }
        return copy;
    }

    private static boolean supportedKind(String kind, boolean historical) {
        if (java.util.Arrays.stream(HistoricalItemKind.values()).anyMatch(item -> item.name().equals(kind))) return true;
        return !historical && java.util.Arrays.stream(net.methanium.veiled.game.items.item.model.ItemKind.values())
            .anyMatch(item -> item.name().equals(kind));
    }

    private static void validateRange(JsonObject policy) throws IOException {
        if (!policy.keySet().equals(Set.of("type", "base", "minimumOffset", "maximumOffset", "step"))) {
            throw new IOException("Invalid historical daily price fields");
        }
        long base = integer(policy, "base");
        long minimum = integer(policy, "minimumOffset");
        long maximum = integer(policy, "maximumOffset");
        long step = integer(policy, "step");
        if (base < 0 || step <= 0 || minimum > maximum || base + minimum < 0 || base + maximum > Integer.MAX_VALUE
                || (maximum - minimum) % step != 0 || (maximum - minimum) / step + 1 > Integer.MAX_VALUE) {
            throw new IOException("Invalid historical daily price range");
        }
    }

    private static int integer(JsonObject object, String key) throws IOException {
        return Math.toIntExact(StrictJson.integer(object, key));
    }
}
