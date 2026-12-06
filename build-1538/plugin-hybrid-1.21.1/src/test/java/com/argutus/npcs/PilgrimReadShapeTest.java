package com.argutus.npcs;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * §M N-2 (1.5.36) pins: the pilgrim read's public, reflection-friendly
 * shape on NpcManager — the exact signatures ArgutusMmo's hook resolves.
 * Behaviour without a server/Faith state: null-id reads are honest
 * (false / null), never fabricated.
 */
class PilgrimReadShapeTest {

    @Test void readSignaturesExistWithExactShapes() throws Exception {
        Method active = NpcManager.class.getMethod("pilgrimActive", UUID.class);
        Method position = NpcManager.class.getMethod("pilgrimPosition", UUID.class);
        Method destination = NpcManager.class.getMethod("pilgrimDestination", UUID.class);
        Method arrived = NpcManager.class.getMethod("pilgrimArrived", UUID.class);
        assertEquals(boolean.class, active.getReturnType());
        assertEquals(String.class, position.getReturnType());
        assertEquals(String.class, destination.getReturnType());
        assertEquals(boolean.class, arrived.getReturnType());
    }
}
