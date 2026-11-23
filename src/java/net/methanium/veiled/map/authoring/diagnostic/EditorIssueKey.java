package net.methanium.veiled.map.authoring.diagnostic;

import net.methanium.veiled.network.view.cartography.MapEditorIssueView;

public record EditorIssueKey(ValidationPass source, String code, EditorIssueSubject subject, String field) {
    public static EditorIssueKey from(ValidationPass source, MapEditorIssueView issue) {
        String path = issue.path();
        EditorIssueSubject subject;
        if (issue.pathSubject() != null) {
            subject = new EditorIssueSubject.Path(issue.pathSubject());
        } else if (issue.cartography() != null) {
            subject = new EditorIssueSubject.Cartography(issue.cartography());
            path = path.replaceAll("\\[\\d+\\]", "[]");
        } else if (path.startsWith("gameDefaults.")) subject = new EditorIssueSubject.Setting(path.substring("gameDefaults.".length()));
        else if (issue.target() != null && (issue.target().kind() == net.methanium.veiled.map.authoring.target.EditorTargetKind.DAY_SPAWN
                || issue.target().kind() == net.methanium.veiled.map.authoring.target.EditorTargetKind.MEETING_AREA)) subject = new EditorIssueSubject.FixedField(path.split("\\.")[0]);
        else if (issue.target() != null) subject = new EditorIssueSubject.Marker(issue.target());
        else if (path.startsWith("playArea") || path.startsWith("verticalBounds")) subject = new EditorIssueSubject.FixedField(path.split("\\.")[0]);
        else {
            var spatial = net.methanium.veiled.map.spatial.SpatialEditorTarget.fromPath(path);
            if (spatial != null) subject = new EditorIssueSubject.Spatial(spatial);
            else if (issue.location() != null) subject = new EditorIssueSubject.World(issue.location());
            else subject = new EditorIssueSubject.Definition(path);
        }
        return new EditorIssueKey(source, issue.code(), subject, path);
    }
}
