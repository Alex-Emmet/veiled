package net.methanium.veiled.tutorial;

public enum TutorialDisposition {
    IN_PROGRESS, PAUSED, SKIPPED, COMPLETED;
    public boolean blocksMatchAdmission() { return this == IN_PROGRESS || this == PAUSED; }
}
