package com.github.mkram17.bazaarutils.utils.storage.profile;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

@Tag("unit")
@DisplayName("ProfileIdentity")
class ProfileIdentityTest {
    private static final UUID PLAYER_ONE = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID PLAYER_TWO = UUID.fromString("00000000-0000-0000-0000-000000000002");

    @ParameterizedTest(name = "profileName=\"{0}\"")
    @EmptySource
    @ValueSource(strings = {" ", "\t\n"})
    @DisplayName("rejects empty and blank profile names")
    void rejectsBlankProfileName(String blankName) {
        assertThrows(IllegalArgumentException.class, () -> new ProfileIdentity(PLAYER_ONE, blankName));
    }

    @Test
    @DisplayName("formats toString as playerUuid:profileName")
    void formatsToStringAsUuidColonProfile() {
        ProfileIdentity identity = new ProfileIdentity(PLAYER_ONE, "Mango");
        assertEquals(PLAYER_ONE + ":Mango", identity.toString());
    }

    @Test
    @DisplayName("treats distinct players sharing a profile name as distinct identities")
    void equalityAndHashCodeIncludePlayerUuidAndProfileName() {
        ProfileIdentity first = new ProfileIdentity(PLAYER_ONE, "Mango");
        ProfileIdentity same = new ProfileIdentity(PLAYER_ONE, "Mango");
        ProfileIdentity otherPlayer = new ProfileIdentity(PLAYER_TWO, "Mango");
        ProfileIdentity otherProfile = new ProfileIdentity(PLAYER_ONE, "Apple");

        assertEquals(first, same);
        assertEquals(first.hashCode(), same.hashCode());
        assertNotEquals(first, otherPlayer);
        assertNotEquals(first, otherProfile);
    }
}
