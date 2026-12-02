package net.methanium.veiled.map.authoring.diagnostic;

import net.methanium.veiled.map.authoring.target.EditorTarget;
import net.methanium.veiled.map.cartography.editing.CartographyIssueTarget;
import net.methanium.veiled.map.spatial.SpatialEditorTarget;
import net.methanium.veiled.map.validation.IssueLocation;
import net.methanium.veiled.map.validation.PathIssueSubject;

public sealed interface EditorIssueSubject {
    record Setting(String id) implements EditorIssueSubject {}
    record FixedField(String field) implements EditorIssueSubject {}
    record Marker(EditorTarget target) implements EditorIssueSubject {}
    record Path(PathIssueSubject target) implements EditorIssueSubject {}
    record Cartography(CartographyIssueTarget target) implements EditorIssueSubject {}
    record Spatial(SpatialEditorTarget target) implements EditorIssueSubject {}
    record World(IssueLocation location) implements EditorIssueSubject {}
    record Definition(String path) implements EditorIssueSubject {}
}
