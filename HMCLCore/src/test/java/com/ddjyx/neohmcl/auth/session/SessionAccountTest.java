// SPDX-License-Identifier: GPL-3.0-or-later WITH AdditionRef-HMCL
package com.ddjyx.neohmcl.auth.session;

import com.ddjyx.neohmcl.JavaFXLauncher;
import com.ddjyx.neohmcl.auth.AuthInfo;
import com.ddjyx.neohmcl.auth.AuthenticationException;
import com.ddjyx.neohmcl.auth.OAuthAccount.WrongAccountException;
import com.ddjyx.neohmcl.auth.yggdrasil.GameProfile;
import com.ddjyx.neohmcl.util.logging.Logger;
import com.google.gson.JsonObject;
import org.jetbrains.annotations.NotNullByDefault;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/// Exercises account creation, persistence and credential renewal without contacting Minecraft Services.
@NotNullByDefault
final class SessionAccountTest {
    /// Profile identity returned for the two credentials belonging to the same player.
    private static final UUID PROFILE_ID = UUID.fromString("e2471adb-97b5-442a-99bd-a4801aa925f4");
    /// Simulates profile lookup, rejection of expired credentials, and a player rename.
    private final SessionAccountFactory factory = new SessionAccountFactory(token -> switch (token) {
        case "test.old.token" -> new GameProfile(PROFILE_ID, "Player");
        case "test.new.token" -> new GameProfile(PROFILE_ID, "Renamed");
        case "test.other.token" -> new GameProfile(new UUID(0, 1), "Other");
        default -> throw new SessionAccount.InvalidTokenException();
    });

    /// Confirms the launch identity comes from the server and credentials survive only in private storage.
    @Test
    void roundTripsVerifiedIdentity() throws AuthenticationException {
        SessionAccount account = factory.create(null, null, " test.old.token ", null, null);
        JsonObject metadata = new JsonObject();
        account.writeMetadata(metadata);
        JsonObject privateData = new JsonObject();
        account.writePrivateData(privateData);
        assertFalse(metadata.toString().contains("test.old.token"));
        assertEquals("<access token>", Logger.filterForbiddenToken("test.old.token"));

        SessionAccount restored = factory.fromStorage(metadata, privateData);
        assertEquals(account.getAccountID(), restored.getAccountID());
        AuthInfo login = restored.logIn();
        assertEquals("Player", login.getUsername());
        assertEquals(PROFILE_ID, login.getUUID());
        assertEquals("test.old.token", login.getAccessToken());
        assertEquals(AuthInfo.USER_TYPE_MSA, login.getUserType());
        assertNotEquals(login.getAccessToken(), restored.playOffline().getAccessToken());
    }

    /// Ensures failed renewal leaves saved credentials intact and successful renewal keeps the account ID.
    @Test
    void renewsOnlyForTheOriginalProfile() throws AuthenticationException {
        JavaFXLauncher.start();
        SessionAccount account = factory.create(null, null, "test.old.token", null, null);
        JsonObject metadata = new JsonObject();
        account.writeMetadata(metadata);
        SessionAccount restored = factory.fromStorage(metadata, new JsonObject());
        assertThrows(SessionAccount.InvalidTokenException.class, restored::logIn);
        assertThrows(WrongAccountException.class, () -> account.logInWithPassword("test.other.token"));
        assertThrows(SessionAccount.InvalidTokenException.class, () -> account.logInWithPassword("expired"));
        assertEquals("test.old.token", account.logIn().getAccessToken());

        restored.logInWithPassword("test.new.token");
        JsonObject renewed = new JsonObject();
        restored.writePrivateData(renewed);
        assertEquals(account.getAccountID(), restored.getAccountID());
        assertEquals("Renamed", renewed.get("profileName").getAsString());
        assertEquals("test.new.token", renewed.get("accessToken").getAsString());
    }

    /// Ensures incomplete credentials and embedded header delimiters never reach the network lookup.
    @Test
    void rejectsMalformedInputBeforeLookup() {
        SessionAccountFactory unusedLookup = new SessionAccountFactory(token -> fail("Unexpected lookup"));
        assertThrows(SessionAccount.InvalidTokenException.class, () -> unusedLookup.create(null, null, null, null, null));
        assertThrows(SessionAccount.InvalidTokenException.class, () -> unusedLookup.create(null, null, " \t", null, null));
        assertThrows(SessionAccount.InvalidTokenException.class, () -> unusedLookup.create(null, null, "a\r\nb", null, null));
    }
}
