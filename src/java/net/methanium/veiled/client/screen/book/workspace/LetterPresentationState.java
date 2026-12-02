package net.methanium.veiled.client.screen.book.workspace;

import net.methanium.veiled.client.screen.*;
import net.methanium.veiled.client.screen.letters.model.LetterParagraph;
import net.methanium.veiled.client.screen.letters.model.LetterModel;

import java.util.List;

final class LetterPresentationState {
    boolean closed;
    boolean pinned;
    boolean unread;
    int scrollLine;
    private List<LetterParagraph> lastContent;

    LetterPresentationState(boolean initiallyClosed) {
        closed = initiallyClosed;
        unread = true;
    }

    void observe(LetterModel model) {
        if (lastContent != null && !lastContent.equals(model.paragraphs())) unread = true;
        lastContent = model.paragraphs();
    }

    void open() {
        closed = false;
        pinned = false;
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
