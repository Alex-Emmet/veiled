package net.methanium.veiled.network.view.cartography;

import net.methanium.veiled.map.cartography.editing.*;

import net.methanium.veiled.network.view.gameplay.*;
import net.methanium.veiled.network.view.gameplay.publicview.*;
import net.methanium.veiled.network.view.gameplay.participant.*;
import net.methanium.veiled.network.view.setup.settings.*;
import net.methanium.veiled.network.view.setup.roster.*;
import net.methanium.veiled.network.view.setup.room.*;
import net.methanium.veiled.network.view.cartography.*;
import net.methanium.veiled.network.view.reference.*;
import net.methanium.veiled.network.view.recap.*;


import net.methanium.veiled.map.validation.IssueSeverity;
import net.methanium.veiled.map.validation.PathIssueSubject;
import net.methanium.veiled.map.authoring.target.EditorTarget;

import java.util.List;

public record MapEditorIssueView(IssueSeverity severity, String code, String path,
        List<String> arguments, String category, EditorTarget target,
        net.methanium.veiled.map.validation.IssueLocation location,
        net.methanium.veiled.map.cartography.editing.CartographyIssueTarget cartography, PathIssueSubject pathSubject) {
    public MapEditorIssueView(IssueSeverity severity, String code, String path, List<String> arguments, String category,
            EditorTarget target, net.methanium.veiled.map.validation.IssueLocation location,
            net.methanium.veiled.map.cartography.editing.CartographyIssueTarget cartography) {
        this(severity, code, path, arguments, category, target, location, cartography, null);
    }
    public MapEditorIssueView(IssueSeverity severity, String code, String path, List<String> arguments,
            String category, EditorTarget target, net.methanium.veiled.map.validation.IssueLocation location) {
        this(severity, code, path, arguments, category, target, location, null);
    }
    public MapEditorIssueView(IssueSeverity severity, String code, String path, List<String> arguments,
            String category, EditorTarget target) {
        this(severity, code, path, arguments, category, target, null, null);
    }
    public MapEditorIssueView {
        arguments = List.copyOf(arguments);
    }
}
