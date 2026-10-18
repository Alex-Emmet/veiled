package net.methanium.veiled.client.screen;

import java.util.List;

final class LetterPresentationState {
    boolean closed;
    boolean pinned;
    boolean unread;
    int scrollLine;
    private List<LetterParagraph> lastContent;

    LetterPresentationState(boolean initiallyClosed) {
        closed = initiallyClosed;
        unread = initiallyClosed;
    }

    void observe(LetterModel model) {
        if (lastContent != null && !lastContent.equals(model.paragraphs())) unread = closed;
        lastContent = model.paragraphs();
    }

    void open() {
        closed = false;
        pinned = false;
        unread = false;
    }

    void close() {
        closed = true;
        pinned = false;
    }

    void markRead() { unread = false; }

    void togglePin() {
        if (closed) pinned = !pinned;
    }
}
