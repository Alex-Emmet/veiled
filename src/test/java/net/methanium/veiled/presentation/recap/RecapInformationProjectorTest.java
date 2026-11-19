package net.methanium.veiled.presentation.recap;

import net.methanium.veiled.game.knowledge.information.value.*;

import org.junit.jupiter.api.Test;
import net.methanium.veiled.game.knowledge.information.value.InformationSubject;
import net.methanium.veiled.game.knowledge.information.value.InformationValue;
import static org.junit.jupiter.api.Assertions.*;

class RecapInformationProjectorTest {
    @Test void shugenjaReadingsAndCopiesDescribeDirectionRatherThanYesOrNo() {
        var projector = new RecapInformationProjector();
        var clockwise = projector.project(InformationValue.yesNo(true), "shugenja_info", InformationSubject.none(), 0);
        var counterclockwise = projector.project(InformationValue.yesNo(false), "collector_copy/shugenja_info", InformationSubject.none(), 2);
        assertEquals("knowledge.veiled.shugenja.clockwise", clockwise.key());
        assertEquals("knowledge.veiled.shugenja.anticlockwise", counterclockwise.key());
        RecapPresentationRegistry.validate(clockwise);
        RecapPresentationRegistry.validate(counterclockwise);
    }
}
