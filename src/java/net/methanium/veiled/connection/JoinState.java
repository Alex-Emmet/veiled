package net.methanium.veiled.connection;


public enum JoinState {
    UNDECIDED,
    EXPLICIT_YES,
    EXPLICIT_NO;

    public boolean participates(boolean online) {
        return switch (this) {
            case UNDECIDED -> online;
            case EXPLICIT_YES -> true;
            case EXPLICIT_NO -> false;
        };
    }
}
