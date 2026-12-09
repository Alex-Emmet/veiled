package net.methanium.veiled.infrastructure.navigation.path;

/**
 * How much of an itinerary was checked against current access. A validated prefix plus compiled destination reachability
 * does not prove that the remaining roads are open, so guidance from a prefix is provisional until the itinerary is full.
 */
public enum RouteGuarantee {
    // Roads up to the prefix boundary passed their access checks; the continuation beyond it is not checked yet.
    PREFIX_VALIDATED,
    // Every road to the destination passed its access checks.
    FULLY_VALIDATED
}
