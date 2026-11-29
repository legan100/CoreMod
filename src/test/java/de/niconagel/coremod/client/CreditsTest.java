package de.niconagel.coremod.client;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

class CreditsTest {

    @Test
    void keepsOrderAndDropsEmptyRoles() {
        List<String[]> roles = ContentSync.credits("""
                {"roles": [{"role": "Chef", "names": ["A", "B"]}, {"role": "Builder", "names": []},
                           {"role": "Developer", "names": ["C"]}]}""");
        assertEquals(2, roles.size());
        assertArrayEquals(new String[]{"Chef", "A, B"}, roles.get(0));
        assertArrayEquals(new String[]{"Developer", "C"}, roles.get(1));
    }
}
