package net.methanium.veiled.client.screen;

record CartographyViewerLayout(UiRect window, UiRect paper, UiRect viewport, UiRect pages) {
    static CartographyViewerLayout compute(int screenWidth, int screenHeight, boolean expanded, boolean showPages) {
        int windowWidth = Math.max(180, Math.min(screenWidth - 16, expanded ? screenWidth - 16 : 520));
        int windowHeight = Math.max(150, Math.min(screenHeight - 16, expanded ? screenHeight - 16 : 410));
        int left = (screenWidth - windowWidth) / 2, top = (screenHeight - windowHeight) / 2;
        UiRect window = new UiRect(left, top, left + windowWidth, top + windowHeight);
        int sidebarWidth = showPages ? Math.min(150, windowWidth / 3) : 0;
        UiRect pages = showPages ? new UiRect(left + 8, top + 30, left + 8 + sidebarWidth, top + windowHeight - 30) : null;
        int paperLeft = showPages ? pages.right() + 6 : left;
        UiRect paper = new UiRect(paperLeft, top, left + windowWidth, top + windowHeight);
        UiRect viewport = paper;
        return new CartographyViewerLayout(window, paper, viewport, pages);
    }

    CartographyViewerLayout fitPage(int pageWidth, int pageHeight) {
        double scale = Math.min(paper.width() / (double) pageWidth, paper.height() / (double) pageHeight);
        int paperWidth = Math.min(paper.width(), Math.max(320, (int) Math.ceil(pageWidth * scale)));
        int paperHeight = Math.min(paper.height(), Math.max(150, (int) Math.ceil(pageHeight * scale)));
        int sidebarWidth = paper.left() - window.left();
        int left = window.left() + (paper.width() - paperWidth) / 2;
        int top = window.top() + (paper.height() - paperHeight) / 2;
        var fittedWindow = new UiRect(left, top, left + sidebarWidth + paperWidth, top + paperHeight);
        var fittedPaper = new UiRect(left + sidebarWidth, top, fittedWindow.right(), fittedWindow.bottom());
        var fittedPages = pages == null ? null : new UiRect(left + 8, top + 30, left + sidebarWidth - 6, fittedWindow.bottom() - 30);
        return new CartographyViewerLayout(fittedWindow, fittedPaper, fittedPaper, fittedPages);
    }
}
