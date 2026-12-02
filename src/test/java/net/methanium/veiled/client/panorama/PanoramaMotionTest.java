package net.methanium.veiled.client.panorama;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PanoramaMotionTest {
    @Test void extractionCountDoesNotAffectHeading() {
        var motion=new PanoramaMotion(2,100_000_000);
        motion.reset(45);
        motion.advance(new PanoramaFrameClock.Stamp(1,0),1,true);
        motion.advance(new PanoramaFrameClock.Stamp(2,100_000_000),1,true);
        for(int i=0;i<100;i++) {
            motion.advance(new PanoramaFrameClock.Stamp(2,100_000_000),1,true);
            assertEquals(45.2f,motion.yaw(),.0001f);
        }
    }
    @Test void visibilityAndSpeedRebaseWithoutCatchup() {
        var motion=new PanoramaMotion(2,100_000_000);
        motion.advance(new PanoramaFrameClock.Stamp(1,0),1,true);
        motion.advance(new PanoramaFrameClock.Stamp(2,10_000_000_000L),1,true);
        assertEquals(.2f,motion.yaw(),.0001f);
        motion.advance(new PanoramaFrameClock.Stamp(3,20_000_000_000L),1,false);
        motion.advance(new PanoramaFrameClock.Stamp(4,30_000_000_000L),1,true);
        motion.advance(new PanoramaFrameClock.Stamp(5,40_000_000_000L),0,true);
        assertEquals(.2f,motion.yaw(),.0001f);
        motion.advance(new PanoramaFrameClock.Stamp(6,40_100_000_000L),1,true);
        assertEquals(.4f,motion.yaw(),.0001f);
    }
    @Test void controllersAndResetAreIndependent() {
        var room=new PanoramaMotion(2,100_000_000);
        var preview=new PanoramaMotion(2,100_000_000);
        room.reset(90);preview.reset(180);
        room.advance(new PanoramaFrameClock.Stamp(1,0),1,true);
        preview.advance(new PanoramaFrameClock.Stamp(1,0),1,true);
        preview.reset(270);
        room.advance(new PanoramaFrameClock.Stamp(2,100_000_000),1,true);
        assertEquals(90.2f,room.yaw(),.0001f);
        assertEquals(270,preview.yaw());
        room.advance(new PanoramaFrameClock.Stamp(1,0),1,true);
        assertEquals(90.2f,room.yaw(),.0001f);
    }
}
