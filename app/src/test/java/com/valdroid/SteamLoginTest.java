package com.valdroid;

import in.dragonbra.javasteam.enums.EResult;
import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class SteamLoginTest {
    @Test public void obsoleteSessionsRequireNewApproval() {
        assertTrue(SteamLogin.requiresNewLogin(EResult.Expired));
        assertTrue(SteamLogin.requiresNewLogin(EResult.Revoked));
        assertTrue(SteamLogin.requiresNewLogin(EResult.AccountLoginDeniedNeedTwoFactor));
    }

    @Test public void steamOrNetworkOutagesDoNotForgetAnAccount() {
        assertFalse(SteamLogin.requiresNewLogin(EResult.NoConnection));
        assertFalse(SteamLogin.requiresNewLogin(EResult.ServiceUnavailable));
        assertFalse(SteamLogin.requiresNewLogin(EResult.Timeout));
        assertFalse(SteamLogin.requiresNewLogin(EResult.AccountLoginDeniedThrottle));
    }
}
