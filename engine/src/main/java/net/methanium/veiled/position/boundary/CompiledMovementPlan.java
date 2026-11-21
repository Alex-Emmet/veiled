package net.methanium.veiled.position.boundary;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

public final class CompiledMovementPlan {
    private final BoundaryGeometryContract contract;
    private final List<CompiledBoundaryVolume> volumes;

    CompiledMovementPlan(BoundaryGeometryContract contract, List<CompiledBoundaryVolume> volumes) {
        this.contract = contract;
        this.volumes = List.copyOf(volumes);
    }

    public BoundaryGeometryContract contract() { return contract; }
    public List<CompiledBoundaryVolume> volumes() { return volumes; }

    public boolean contains(BoundaryBox body) {
        return volumes.stream().allMatch(volume -> volume.contains(body));
    }

    // Publication can validate a required placement with room for the contact skin on every face.
    public void requirePlacement(BoundaryBox body) {
        double skin = contract.contactSkin();
        for (var volume : volumes) {
            var local = body.relativeTo(volume.origin());
            boolean nearPlane = volume.planes().stream().anyMatch(plane -> {
                var normal = plane.normal();
                return plane.offset() - local.support(normal) <= skin * (Math.abs(normal.x()) + Math.abs(normal.z()));
            });
            boolean nearSolid = volume.forbidden().stream().anyMatch(solid ->
                solid.minX() - local.maxX() <= skin && local.minX() - solid.maxX() <= skin
                    && solid.minZ() - local.maxZ() <= skin && local.minZ() - solid.maxZ() <= skin);
            if (nearPlane || nearSolid) {
                throw new IllegalArgumentException("Insufficient body clearance in " + volume.source().id());
            }
        }
    }

    public boolean canTraverse(BoundaryBox start, BoundaryVector delta) {
        if (!contains(start)) {
            return false;
        }
        var hit = firstHit(start, delta);
        return completes(hit) && contains(start.moved(delta));
    }

    public BoundaryMove slide(BoundaryBox start, BoundaryVector wanted) {
        if (!contains(start)) {
            throw new IllegalStateException("Invalid starting body");
        }

        double skin = contract.contactSkin();
        double threshold = skin * skin;
        var legs = new ArrayList<BoundaryVector>();
        var contacts = new LinkedHashSet<BoundaryContact>();
        var normals = new LinkedHashSet<BoundaryVector>();
        var accepted = BoundaryVector.ZERO;
        var remaining = wanted;
        for (int iteration = 0; iteration < contract.maxContactIterations(); iteration++) {
            if (remaining.squared() <= threshold) {
                break;
            }
            var body = start.moved(accepted);
            var hit = firstHit(body, remaining);
            double fraction = hit == null ? 1 : hit.fraction();
            if (hit != null) {
                double retreat = 0;
                for (var contact : hit.contacts()) {
                    double approach = contact.normal().dot(remaining);
                    if (approach > 0) {
                        retreat = Math.max(retreat, skin / approach);
                    }
                }
                fraction = Math.max(0, fraction - retreat);
            }

            var step = remaining.mul(fraction);
            var total = accepted.add(step);
            if (hit != null && !checkedContactLeg(start, body, accepted, step)) {
                fraction = safeContactFraction(start, body, accepted, remaining, fraction);
                step = remaining.mul(fraction);
                total = accepted.add(step);
            }
            if (!contains(start.moved(total))) {
                throw new IllegalStateException("Unverified movement leg");
            }
            if (!step.equals(BoundaryVector.ZERO)) {
                legs.add(step);
                accepted = total;
            }
            if (hit == null) {
                remaining = BoundaryVector.ZERO;
                break;
            }

            contacts.addAll(hit.contacts());
            hit.contacts().forEach(contact -> normals.add(contact.normal()));
            remaining = BoundaryContactProjection.project(remaining.mul(1 - fraction), normals, skin);
        }
        return new BoundaryMove(accepted, legs, List.copyOf(contacts), remaining.squared() > threshold);
    }

    private double safeContactFraction(BoundaryBox start, BoundaryBox body, BoundaryVector accepted,
                                       BoundaryVector motion, double roundedContact) {
        // A world-coordinate ULP can exceed the skin. Keep a verified prefix before projecting.
        double safe = 0;
        for (int i = 0; i < 53; i++) {
            double middle = safe + (roundedContact - safe) / 2;
            if (checkedContactLeg(start, body, accepted, motion.mul(middle))) {
                safe = middle;
            } else {
                roundedContact = middle;
            }
        }
        return safe;
    }

    private boolean checkedContactLeg(BoundaryBox start, BoundaryBox body, BoundaryVector accepted,
                                      BoundaryVector step) {
        var hit = firstHit(body, step);
        return completes(hit) && contains(start.moved(accepted.add(step)));
    }

    private static boolean completes(ContactHit hit) {
        return hit == null || hit.fraction() == 1;
    }

    private record ContactHit(double fraction, List<BoundaryContact> contacts) {}

    private ContactHit firstHit(BoundaryBox body, BoundaryVector delta) {
        double earliest = Double.POSITIVE_INFINITY;
        var contacts = new ArrayList<BoundaryContact>();
        for (var volume : volumes) {
            var hit = HorizontalBoundaryMath.firstHit(body, delta, volume, contract.contactSkin());
            if (hit == null) {
                continue;
            }
            if (hit.fraction() < earliest) {
                earliest = hit.fraction();
                contacts.clear();
            }
            if (hit.fraction() == earliest) {
                for (var normal : hit.normals()) {
                    contacts.add(new BoundaryContact(volume.source().id(), normal));
                }
            }
        }
        return contacts.isEmpty() ? null : new ContactHit(earliest, contacts);
    }
}
