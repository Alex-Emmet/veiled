package net.methanium.veiled.server.lobby.bootstrap;

import java.io.IOException;
import java.nio.file.NoSuchFileException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.infrastructure.acoustic.geometry.InvalidAcousticArtifactException;
import net.methanium.veiled.infrastructure.navigation.storage.InvalidNavigationArtifactException;
import net.methanium.veiled.infrastructure.world.SpatialArtifactPins;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.infrastructure.world.template.TemplateManifest;
import net.methanium.veiled.server.lobby.content.HostContentSnapshot;
import net.methanium.veiled.server.lobby.LobbyArtifactIntegrityException;
import net.methanium.veiled.server.lobby.LobbyRelease;
import net.methanium.veiled.server.lobby.LobbyReleaseCodec;
import net.methanium.veiled.server.lobby.LobbyReleaseIdentity;
import net.methanium.veiled.server.lobby.LobbyReleaseStore;
import net.methanium.veiled.server.lobby.PrimaryLobbyCompatibility;
import net.methanium.veiled.server.lobby.PrimaryLobbyHostContract;

final class PrimaryLobbyCandidates {
    record Resolved(String selection, LobbyReleaseIdentity identity, LobbyRelease release, String stem,
            VerifiedLobbyBundle bundle) {}
    record Preparation(Resolved resolved, RetainedLobbyBundleStore.Acquired claim,
            PrimaryLobbyHostContract host, HostContentSnapshot content, boolean fallback) {}

    private final RetainedLobbyBundleStore bundles;
    private final LobbyReleaseStore releases;
    private final SpatialArtifactPins pins;

    PrimaryLobbyCandidates(RetainedLobbyBundleStore bundles, LobbyReleaseStore releases, SpatialArtifactPins pins) {
        this.bundles = bundles;
        this.releases = releases;
        this.pins = pins;
    }

    Preparation resolve(UUID owner, String selected, Optional<LobbyReleaseIdentity> pinned, PrimaryLobbyHostContract host,
            HostContentSnapshot content, List<PrimaryLobbyReceipt> fallback, IoCancellation cancellation) throws IOException {
        try {
            return prepareSelected(owner, selected, pinned, host, content, cancellation);
        } catch (CandidateContentRejected failure) {
            return fallback(owner, selected, host, content, fallback, failure, cancellation);
        }
    }

    Preparation fallback(UUID owner, String selected, PrimaryLobbyHostContract host, HostContentSnapshot content,
            List<PrimaryLobbyReceipt> fallback, CandidateContentRejected failure, IoCancellation cancellation) throws IOException {
        var rejected = new ArrayList<CandidateContentRejected>();
        rejected.add(failure);
        for (var receipt : fallback) {
            cancellation.check();
            try {
                var preparation = prepareFallback(owner, selected, receipt, host, content, cancellation);
                Veiled.LOGGER.warn("Selected lobby release {} was rejected. Using retained release {}. Rejections: {}",
                    selected, receipt.identity().releaseId(), rejected);
                return preparation;
            } catch (CandidateContentRejected unusable) {
                rejected.add(unusable);
            }
        }
        var unavailable = new IOException("No compatible primary lobby candidate for " + selected);
        rejected.forEach(unavailable::addSuppressed);
        throw unavailable;
    }

    private Preparation prepareSelected(UUID owner, String selected, Optional<LobbyReleaseIdentity> pinned,
            PrimaryLobbyHostContract host, HostContentSnapshot content, IoCancellation cancellation) throws IOException {
        LobbyReleaseCodec.Document document;
        try {
            document = releases.readDocument(selected, cancellation);
        } catch (LobbyReleaseCodec.InvalidManifest | NoSuchFileException invalid) {
            throw reject(CandidateContentRejected.Reason.MANIFEST_INVALID, invalid);
        }
        var identity = document.identity();
        if (pinned.isPresent() && !pinned.get().equals(identity)) {
            throw new CandidateContentRejected(CandidateContentRejected.Reason.IDENTITY_CHANGED,
                "Selected lobby manifest does not match the pinned identity: " + selected, null);
        }
        try (var sourcePin = pins.pin(identity.templateId(), identity.artifactRevision())) {
            return releases.withCurrentDocument(document, () -> {
                String stem = verifyContent(() -> {
                    releases.verify(document.release(), cancellation);
                    return releases.runtimeStem(document.release());
                });
                requireHost(host, content, document.release(), stem);
                var acquired = bundles.obtain(owner, document, cancellation);
                return new Preparation(new Resolved(selected, identity, document.release(), stem, acquired.bundle()), acquired, host, content, false);
            });
        } catch (LobbyReleaseCodec.InvalidManifest invalid) {
            throw reject(CandidateContentRejected.Reason.MANIFEST_INVALID, invalid);
        } catch (LobbyArtifactIntegrityException invalid) {
            throw reject(CandidateContentRejected.Reason.IDENTITY_CHANGED, invalid);
        }
    }

    private Preparation prepareFallback(UUID owner, String selected, PrimaryLobbyReceipt receipt, PrimaryLobbyHostContract host,
            HostContentSnapshot content, IoCancellation cancellation) throws IOException {
        var acquired = bundles.open(owner, receipt.identity(), cancellation);
        boolean prepared = false;
        try {
            var bundle = acquired.bundle();
            String stem = verifyContent(() -> bundle.verifyForInstallation(cancellation));
            requireHost(host, content, bundle.release(), stem);
            prepared = true;
            return new Preparation(new Resolved(selected, receipt.identity(), bundle.release(), stem, bundle), acquired, host, content, true);
        } finally {
            if (!prepared) acquired.close();
        }
    }

    private static String verifyContent(LobbyReleaseStore.IoOperation<String> verify) throws IOException {
        try {
            return verify.run();
        } catch (NoSuchFileException missing) {
            throw reject(CandidateContentRejected.Reason.ARTIFACT_MISSING, missing);
        } catch (LobbyArtifactIntegrityException | TemplateManifest.InvalidManifest | InvalidAcousticArtifactException
                | InvalidNavigationArtifactException invalid) {
            throw reject(CandidateContentRejected.Reason.ARTIFACT_INVALID, invalid);
        }
    }

    private static void requireHost(PrimaryLobbyHostContract host, HostContentSnapshot content, LobbyRelease release, String stem)
            throws CandidateContentRejected {
        if (host == null) return;

        try {
            if (content == null) PrimaryLobbyCompatibility.require(host, release, stem);
            else PrimaryLobbyCompatibility.require(host, content, release, stem);
        } catch (PrimaryLobbyCompatibility.Rejected invalid) {
            throw reject(CandidateContentRejected.Reason.HOST_INCOMPATIBLE, invalid);
        }
    }

    private static CandidateContentRejected reject(CandidateContentRejected.Reason reason, IOException invalid) {
        return new CandidateContentRejected(reason, invalid.getMessage(), invalid);
    }
}
