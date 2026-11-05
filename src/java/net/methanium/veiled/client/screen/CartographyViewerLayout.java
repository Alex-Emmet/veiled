package net.methanium.veiled.client.screen;

record CartographyViewerLayout(UiRect window, UiRect paper, UiRect viewport, UiRect pages) {
    static CartographyViewerLayout compute(int screenWidth, int screenHeight, boolean expanded, boolean showPages) {
        int windowWidth = Math.max(180, Math.min(screenWidth - 16, expanded ? screenWidth - 16 : 440));
        int windowHeight = Math.max(150, Math.min(screenHeight - 16, expanded ? screenHeight - 16 : 350));
        int left = (screenWidth - windowWidth) / 2, top = (screenHeight - windowHeight) / 2;
        UiRect window = new UiRect(left, top, left + windowWidth, top + windowHeight);
        int sidebarWidth = showPages ? Math.min(150, windowWidth / 3) : 0;
        UiRect pages = showPages ? new UiRect(left + 8, top + 30, left + 8 + sidebarWidth, top + windowHeight - 30) : null;
        int paperLeft = showPages ? pages.right() + 6 : left + 8;
        UiRect paper = new UiRect(paperLeft, top + 30, left + windowWidth - 8, top + windowHeight - 30);
        UiRect viewport = new UiRect(paper.left() + 12, paper.top() + 24, paper.right() - 12, paper.bottom() - 12);
        return new CartographyViewerLayout(window, paper, viewport, pages);
    }
}
