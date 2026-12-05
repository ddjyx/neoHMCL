// SPDX-License-Identifier: GPL-3.0-or-later WITH AdditionRef-HMCL
package com.ddjyx.neohmcl.auth.session;

import com.ddjyx.neohmcl.auth.*;
import com.ddjyx.neohmcl.auth.yggdrasil.GameProfile;
import com.ddjyx.neohmcl.util.function.ExceptionalFunction;
import com.ddjyx.neohmcl.util.gson.JsonUtils;
import com.google.gson.JsonObject;
import org.glavo.uuid.UUIDs;
import org.jetbrains.annotations.NotNullByDefault;
import org.jetbrains.annotations.Nullable;

import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

/// Creates session accounts by resolving the supplied bearer token to a Minecraft profile.
@NotNullByDefault
public final class SessionAccountFactory extends AccountFactory<SessionAccount> {
    /// Allowed characters in an OAuth bearer credential (RFC 6750 section 2.1).
    private static final Pattern BEARER_TOKEN = Pattern.compile("[A-Za-z0-9._~+/-]+=*");
    /// Looks up the authenticated Java Edition profile.
    private final ExceptionalFunction<String, GameProfile, AuthenticationException> lookup;

    /// Uses the supplied profile lookup for both account creation and subsequent logins.
    public SessionAccountFactory(ExceptionalFunction<String, GameProfile, AuthenticationException> lookup) {
        this.lookup = lookup;
    }

    /// Requests one masked access token from the account form.
    @Override
    public AccountLoginType getLoginType() {
        return AccountLoginType.ACCESS_TOKEN;
    }

    /// Trims pasted whitespace and rejects malformed credentials before constructing an HTTP header.
    static String normalizeToken(@Nullable String input) throws SessionAccount.InvalidTokenException {
        String token = input == null ? "" : input.strip();
        if (!BEARER_TOKEN.matcher(token).matches())
            throw new SessionAccount.InvalidTokenException();
        return token;
    }

    /// Verifies the credential before allocating and returning a new account entry.
    @Override
    public SessionAccount create(@Nullable CharacterSelector selector, @Nullable String username, @Nullable String password,
                                 @Nullable ProgressCallback progressCallback, @Nullable Object additionalData) throws AuthenticationException {
        String token = normalizeToken(password);
        GameProfile profile = lookup.apply(token);
        AuthInfo session = new AuthInfo(profile.getName(), profile.getId(), token, AuthInfo.USER_TYPE_MSA, "{}");
        return new SessionAccount(AccountID.generate(), session, lookup);
    }

    /// Restores the profile locally. Missing private credentials can be supplied at the next login.
    @Override
    public SessionAccount fromStorage(JsonObject metadata, JsonObject privateData) {
        UUID id = UUIDs.parse(Objects.requireNonNull(JsonUtils.getString(metadata, "profileID"), "profileID is missing"));
        String name = Objects.requireNonNullElse(JsonUtils.getString(privateData, "profileName"), id.toString());
        String token = Objects.requireNonNullElse(JsonUtils.getString(privateData, "accessToken"), "");
        return new SessionAccount(Account.readAccountID(metadata), new AuthInfo(name, id, token, AuthInfo.USER_TYPE_MSA, "{}"), lookup);
    }
}
