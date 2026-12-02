package net.methanium.veiled.network.photography;

public enum PhotographOpenFailure {
    NO_MATCH,
    NOT_PARTICIPANT,
    NOT_ALIVE,
    INVALID_ITEM,
    WRONG_LOCATION,
    NOT_DEVELOPED,
    NOT_AUTHORIZED,
    IMAGE_UNAVAILABLE,
    INTERNAL_ERROR;

    public String translationKey() {
        return switch (this) {
            case NO_MATCH -> "message.veiled.photograph.no_match";
            case NOT_PARTICIPANT, NOT_AUTHORIZED -> "message.veiled.photograph.access_denied";
            case NOT_ALIVE -> "message.veiled.photograph.unavailable";
            case INVALID_ITEM, WRONG_LOCATION -> "message.veiled.photograph.invalid_item";
            case NOT_DEVELOPED -> "message.veiled.photograph.not_developed";
            case IMAGE_UNAVAILABLE -> "message.veiled.photograph.image_unavailable";
            case INTERNAL_ERROR -> "message.veiled.photograph.view_failed";
        };
    }
}
