package de.niconagel.coremod.utils;

import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

class PermissionCacheTest {

    /** Beispiel-Antwort von GET /api/community/users/uuid/&lt;uuid&gt;/roles (gekürzt). */
    @Test
    void readsRolesEndpoint() throws Exception {
        PermissionCache.PlayerPermission permission = PermissionCache.parsePlayerData("""
                {
                  "status": "success",
                  "username": "Max_Builder",
                  "uuid": "a1b2c3d4-e5f6-7890-abcd-ef1234567890",
                  "highest_role": "Builder",
                  "role": "Builder",
                  "roles": ["Builder", "TF"],
                  "permissions": {"all_permissions": false, "is_admin": false, "can_build": true, "can_drive": true},
                  "data": {
                    "id": 42,
                    "username": "Max_Builder",
                    "highest_role": "Builder",
                    "roles": ["Builder", "TF"],
                    "permissions": {"all_permissions": false, "is_admin": false, "can_build": true, "can_drive": true,
                                    "can_signal": false, "can_design": false}
                  }
                }
                """);

        assertEquals("Max_Builder", permission.username());
        assertEquals("a1b2c3d4-e5f6-7890-abcd-ef1234567890", permission.apiUuid());
        assertEquals("Builder", permission.role());
        assertEquals(Set.of("Builder", "TF"), permission.roles());
    }
}
