package net.methanium.veiled.server.match;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.map.model.position.PositionTarget;

final class HouseRegionIndex {
    private record House(UUID owner, int order, PositionTarget target) {
        double left() { return target.anchor().x() - target.horizontalRadius(); }
        double right() { return target.anchor().x() + target.horizontalRadius(); }
    }

    private record Node(double split, List<House> crossing, Node left, Node right) {
        static Node build(List<House> houses) {
            if (houses.isEmpty()) return null;
            double split = houses.get(houses.size() / 2).target().anchor().x();
            var left = new ArrayList<House>();
            var right = new ArrayList<House>();
            var crossing = new ArrayList<House>();
            for (var house : houses) {
                if (house.right() < split) left.add(house);
                else if (house.left() > split) right.add(house);
                else crossing.add(house);
            }
            crossing.sort(Comparator.comparingInt(House::order));
            return new Node(split, crossing, build(left), build(right));
        }

        House firstContaining(double x, double y, double z, House best) {
            for (var house : crossing) {
                if (best != null && best.order() <= house.order()) break;
                if (house.target().contains(x, y, z)) {
                    best = house;
                    break;
                }
            }
            var branch = x < split ? left : right;
            return branch == null ? best : branch.firstContaining(x, y, z, best);
        }
    }

    private final Node root;

    HouseRegionIndex(GameSession session, List<GamePlayer> seatOrder) {
        var houses = new ArrayList<House>();
        for (int index = 0; index < seatOrder.size(); index++) {
            var player = seatOrder.get(index);
            houses.add(new House(player.id(), index, session.slot(player).house().target()));
        }
        houses.sort(Comparator.comparingDouble(house -> house.target().anchor().x()));
        root = Node.build(houses);
    }

    UUID owner(double x, double y, double z) {
        var house = root == null ? null : root.firstContaining(x, y, z, null);
        return house == null ? null : house.owner();
    }
}
