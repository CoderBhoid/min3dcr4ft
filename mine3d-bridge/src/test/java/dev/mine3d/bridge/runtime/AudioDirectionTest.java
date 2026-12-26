package dev.mine3d.bridge.runtime;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class AudioDirectionTest {
    @Test
    void classifiesRelativeAndNearOrigins() {
        assertEquals("self", AudioDirection.classify(10.0, 5.0, 0.0, 0.0f, true));
        assertEquals("self", AudioDirection.classify(0.2, 0.5, 0.2, 90.0f, false));
        assertEquals("above", AudioDirection.classify(0.1, 2.5, 0.1, 0.0f, false));
        assertEquals("below", AudioDirection.classify(0.1, -2.5, 0.1, 0.0f, false));
    }

    @Test
    void classifiesCardinalsAcrossAllFourFacings() {
        assertEquals("front", AudioDirection.classify(0, 0, 5, 0f, false));
        assertEquals("back", AudioDirection.classify(0, 0, -5, 0f, false));
        assertEquals("right", AudioDirection.classify(-5, 0, 0, 0f, false));
        assertEquals("left", AudioDirection.classify(5, 0, 0, 0f, false));

        assertEquals("front", AudioDirection.classify(-5, 0, 0, 90f, false));
        assertEquals("back", AudioDirection.classify(5, 0, 0, 90f, false));
        assertEquals("right", AudioDirection.classify(0, 0, -5, 90f, false));
        assertEquals("left", AudioDirection.classify(0, 0, 5, 90f, false));

        assertEquals("front", AudioDirection.classify(0, 0, -5, 180f, false));
        assertEquals("back", AudioDirection.classify(0, 0, 5, -180f, false));
        assertEquals("right", AudioDirection.classify(5, 0, 0, 180f, false));
        assertEquals("left", AudioDirection.classify(-5, 0, 0, 180f, false));

        assertEquals("front", AudioDirection.classify(5, 0, 0, -90f, false));
        assertEquals("back", AudioDirection.classify(-5, 0, 0, 270f, false));
        assertEquals("right", AudioDirection.classify(0, 0, 5, -90f, false));
        assertEquals("left", AudioDirection.classify(0, 0, -5, 270f, false));
    }

    @Test
    void classifiesDiagonalsAndVerticalModifiers() {
        assertEquals("front-right", AudioDirection.classify(-4, 0, 4, 0f, false));
        assertEquals("back-right", AudioDirection.classify(-4, 0, -4, 0f, false));
        assertEquals("back-left", AudioDirection.classify(4, 0, -4, 0f, false));
        assertEquals("front-left", AudioDirection.classify(4, 0, 4, 0f, false));

        assertEquals("front-above", AudioDirection.classify(0, 4.0, 3.0, 0f, false));
        assertEquals("left-below", AudioDirection.classify(3.0, -4.0, 0, 0f, false));
        assertEquals("back", AudioDirection.classify(0, 1.5, -3.0, 0f, false));
    }
}
