package net.methanium.veiled.recap;

import org.junit.jupiter.api.Test;
import net.methanium.veiled.game.information.InformationSubject;
import net.methanium.veiled.game.information.InformationValue;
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
