package io.github.lengsukq.opaldesk.daemon.platform;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ExternalGestureNavControllerTest {
    @Test public void parsesSecureSettingValues() {
        assertEquals(2, ExternalGestureNavController.parseMode("2\n"));
        assertEquals(0, ExternalGestureNavController.parseMode(" 0 "));
        assertEquals(-1, ExternalGestureNavController.parseMode(""));
        assertEquals(-1, ExternalGestureNavController.parseMode(null));
        assertEquals(-1, ExternalGestureNavController.parseMode("two"));
        assertEquals(-1, ExternalGestureNavController.parseMode("-1"));
    }

    @Test public void onlyGestureModeNeedsSuppression() {
        assertTrue(ExternalGestureNavController.needsSuppression(2));
        assertFalse(ExternalGestureNavController.needsSuppression(0));
        assertFalse(ExternalGestureNavController.needsSuppression(1));
        assertFalse(ExternalGestureNavController.needsSuppression(-1));
    }
}
