// SPDX-License-Identifier: GPL-3.0-or-later WITH AdditionRef-HMCL
package com.ddjyx.neohmcl.auth.session;

import com.ddjyx.neohmcl.auth.AccountID;
import com.ddjyx.neohmcl.auth.AuthInfo;
import com.ddjyx.neohmcl.auth.AuthenticationException;
import com.ddjyx.neohmcl.auth.ClassicAccount;
import com.ddjyx.neohmcl.auth.CredentialExpiredException;
import com.ddjyx.neohmcl.auth.OAuthAccount.WrongAccountException;
import com.ddjyx.neohmcl.auth.yggdrasil.GameProfile;
import com.ddjyx.neohmcl.util.function.ExceptionalFunction;
import com.ddjyx.neohmcl.util.logging.Logger;
import com.google.gson.JsonObject;
import org.jetbrains.annotations.NotNullByDefault;

import java.util.UUID;

/// A Minecraft Java Edition account authenticated with a user-supplied access token.
@NotNullByDefault
public final class SessionAccount extends ClassicAccount {
    /// Resolves the token's owner through Minecraft Services.
    private final ExceptionalFunction<String, GameProfile, AuthenticationException> lookup;
    /// The last known profile and its credential, published together for account storage and launch.
    private volatile AuthInfo session;

    /// Creates an account from a verified session or from previously saved account data.
    SessionAccount(AccountID accountID, AuthInfo session, ExceptionalFunction<String, GameProfile, AuthenticationException> lookup) {
        super(accountID);
        this.lookup = lookup;
        this.session = session;
        Logger.registerAccessToken(session.getAccessToken());
    }

    /// Returns the Minecraft role name displayed in the account list.
    @Override
    public String getProfileName() {
        return session.getUsername();
    }

    /// Returns the Minecraft profile ID to which replacement credentials must belong.
    @Override
    public UUID getProfileID() {
        return session.getUUID();
    }

    /// Identifies the profile in the credential renewal dialog.
    @Override
    public String getLoginName() {
        return getProfileName();
    }

    /// Validates the stored credential and updates the name if the player renamed their profile.
    @Override
    public synchronized AuthInfo logIn() throws AuthenticationException {
        return logInWithPassword(session.getAccessToken());
    }

    /// Replaces the saved token only after verifying that it belongs to the same profile.
    @Override
    public synchronized AuthInfo logInWithPassword(String password) throws AuthenticationException {
        String token = SessionAccountFactory.normalizeToken(password);
        GameProfile profile = lookup.apply(token);
        if (!getProfileID().equals(profile.getId()))
            throw new WrongAccountException(getProfileID(), profile.getId());

        if (!token.equals(session.getAccessToken()) || !profile.getName().equals(getProfileName())) {
            Logger.registerAccessToken(token);
            session = new AuthInfo(profile.getName(), profile.getId(), token, AuthInfo.USER_TYPE_MSA, "{}");
            invalidate();
        }
        return session;
    }

    /// Launches with the cached profile and a placeholder credential when the user chooses offline play.
    @Override
    public AuthInfo playOffline() {
        return new AuthInfo(getProfileName(), getProfileID(), "0", AuthInfo.USER_TYPE_MSA, "{}");
    }

    /// Stores the stable launcher account ID and the public Minecraft profile ID.
    @Override
    public void writeMetadata(JsonObject metadata) {
        super.writeMetadata(metadata);
        metadata.addProperty("profileID", getProfileID().toString());
    }

    /// Stores the profile name and its access token in the account credential store.
    @Override
    public void writePrivateData(JsonObject privateData) {
        super.writePrivateData(privateData);
        AuthInfo current = session;
        privateData.addProperty("profileName", current.getUsername());
        privateData.addProperty("accessToken", current.getAccessToken());
    }

    /// Indicates that the user must supply a valid Minecraft Services access token.
    @NotNullByDefault
    public static final class InvalidTokenException extends CredentialExpiredException {
        /// Creates a diagnostic without including any part of the input credential.
        public InvalidTokenException() {
            super("Invalid or expired Minecraft access token");
        }
    }
}
