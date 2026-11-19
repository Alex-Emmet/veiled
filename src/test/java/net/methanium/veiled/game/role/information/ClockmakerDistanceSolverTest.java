package net.methanium.veiled.game.role.information;

import net.methanium.veiled.game.knowledge.information.publicmodel.*;

import static org.junit.jupiter.api.Assertions.*;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import net.methanium.veiled.game.content.role.definition.*;
import net.methanium.veiled.game.content.role.transition.*;
import net.methanium.veiled.game.content.role.setup.*;
import net.methanium.veiled.game.content.role.roster.model.*;
import net.methanium.veiled.game.content.role.roster.search.*;
import net.methanium.veiled.game.content.role.roster.calibration.*;

class ClockmakerDistanceSolverTest {
    @Test
    void exactDistanceSetMatchesEverySmallSeatingAssignment() {
        for (int seats = 2; seats <= 9; seats++) {
            for (int instigators = 1; instigators < seats; instigators++) {
                for (int accomplices = 1; accomplices <= seats - instigators; accomplices++) {
                    Set<Integer> expected = new HashSet<>();
                    enumerate(new int[seats], 0, instigators, accomplices, expected);
                    var scenario = new RosterScenario(new RosterCounts(seats - instigators - accomplices, 0,
                        accomplices, instigators), Set.of(), Set.of());
                    var actual = PublicRosterPossibilities.possibleClockmakerDistances(new PublicRosterModel(seats, List.of(scenario)));
                    assertEquals(expected, actual, seats + ":" + instigators + ":" + accomplices);
                }
            }
        }
    }

    private void enumerate(int[] seats, int index, int instigators, int accomplices, Set<Integer> distances) {
        if (instigators < 0 || accomplices < 0 || instigators + accomplices > seats.length - index) return;
        if (index == seats.length) {
            int nearest = seats.length;
            for (int first = 0; first < seats.length; first++) for (int second = 0; second < seats.length; second++) {
                if (seats[first] == 1 && seats[second] == 2) {
                    int distance = Math.abs(first - second);
                    nearest = Math.min(nearest, Math.min(distance, seats.length - distance));
                }
            }
            distances.add(nearest);
            return;
        }
        for (int kind = 0; kind <= 2; kind++) {
            seats[index] = kind;
            enumerate(seats, index + 1, instigators - (kind == 1 ? 1 : 0), accomplices - (kind == 2 ? 1 : 0), distances);
        }
    }
}
