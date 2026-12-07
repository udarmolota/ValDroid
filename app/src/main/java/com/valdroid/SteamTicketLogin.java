package com.valdroid;

import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import in.dragonbra.javasteam.enums.EResult;
import in.dragonbra.javasteam.steam.authentication.AuthPollResult;
import in.dragonbra.javasteam.steam.authentication.AuthSessionDetails;
import in.dragonbra.javasteam.steam.authentication.CredentialsAuthSession;
import in.dragonbra.javasteam.steam.authentication.IAuthenticator;
import in.dragonbra.javasteam.steam.authentication.SteamAuthentication;
import in.dragonbra.javasteam.steam.handlers.steamauthticket.SteamAuthTicket;
import in.dragonbra.javasteam.steam.handlers.steamauthticket.TicketInfo;
import in.dragonbra.javasteam.steam.handlers.steamuser.LogOnDetails;
import in.dragonbra.javasteam.steam.handlers.steamuser.SteamUser;
import in.dragonbra.javasteam.steam.handlers.steamuser.callback.AccountInfoCallback;
import in.dragonbra.javasteam.steam.handlers.steamuser.callback.LoggedOnCallback;
import in.dragonbra.javasteam.steam.steamclient.SteamClient;
import in.dragonbra.javasteam.steam.steamclient.callbackmgr.CallbackManager;
import in.dragonbra.javasteam.steam.steamclient.callbacks.ConnectedCallback;
import in.dragonbra.javasteam.steam.steamclient.callbacks.DisconnectedCallback;

/**
 * Crossplay on the native engine: the Steam side of Valheim's PlayFab login, done by the launcher.
 * Valheim logs in to PlayFab with a Steam session ticket (PlayFabAuthWithSteam), and there is no Steam
 * client on the phone, so before the launch this signs in with JavaSteam (approved in Steam Mobile, as
 * for the cloud saves; the password is used for this sign-in only and never stored), asks Steam for a
 * session ticket for Valheim and writes it to a file. The game's libsteam_api stub hands it to the game
 * (VALDROID_STEAM_TICKET, see tools/steam-stub-arm64/gen_steam_stub.py) together with the real SteamID
 * and name. Steam drops a session's tickets when it signs off, so the connection stays up for
 * {@link #HOLD_MS} after the launch, long enough for the game to start and PlayFab to check the ticket,
 * and then closes. The ticket itself is never logged.
 *
 * The same sign-in also sends the game's Steam achievements when that is on (SteamStatsSync), before
 * the game starts; without crossplay the session then ends right away. A failed achievements sync
 * does not stop the launch.
 *
 * Steam playtime (2026-12): with that on, the session stays up while the game runs, marked as playing
 * Valheim (ClientGamesPlayed), and Steam counts the hours; it ends when the game's process is gone.
 * The sign-in is a SteamLogin (PR #26): a saved session signs in without Steam Mobile, and a sign-in
 * with "Remember" ticked saves one (encrypted, SteamSessionStore).
 */
public class SteamTicketLogin implements Runnable {
    private static final String TAG = "ValDroid/Crossplay";
    private static final int VALHEIM = 892970;
    /** How long the Steam session outlives the ticket: game start (about a minute) plus PlayFab's check. */
    public static final long HOLD_MS = 5 * 60 * 1000L;
    /** Playtime: how long to wait for the game's process to appear (the first start builds an archive). */
    private static final long GAME_START_WAIT_MS = 10 * 60 * 1000L;
    /** Playtime: a cap, in case the process check never sees the game end. */
    private static final long PLAY_MAX_MS = 24L * 60 * 60 * 1000;

    /** What the game gets: its SteamID and name, the file the ticket is in, and the achievements sync. */
    public static final class Result {
        public final long steamId;
        public final String persona;   // null when Steam did not send it in time
        public final File ticketFile;  // null: no crossplay this launch
        public final int achievementsSent;       // new achievements stored; -1 when not synced
        public final String achievementsError;   // why the sync failed, or null
        Result(long steamId, String persona, File ticketFile, int achievementsSent, String achievementsError) {
            this.steamId = steamId; this.persona = persona; this.ticketFile = ticketFile;
            this.achievementsSent = achievementsSent; this.achievementsError = achievementsError;
        }
    }

    public interface Listener {
        /** Steam Guard code prompt (only if the account is not approved via the Steam Mobile push). */
        CompletableFuture<String> requestSteamGuardCode(boolean previousWrong, String email);
        /** A step for the waiting dialog. */
        void onProgress(String message);
        /** Done (the ticket written, achievements sent): launch the game. With a ticket the Steam
         *  session stays up for HOLD_MS. */
        void onReady(Result result);
        /** Sign-in or ticket failed; nothing was written. */
        void onFailed(String message);
    }

    private final SteamLogin login;
    private final File ticketFile;   // null: no crossplay
    private final File statsFile;    // null: no achievements sync
    /** Playtime: whether the game's process is running; null = no playtime this launch. */
    private final java.util.function.BooleanSupplier gameRunning;
    private final Listener listener;
    private SteamClient steamClient;
    private CallbackManager manager;
    private SteamUser steamUser;
    private volatile boolean running;
    private volatile boolean started;
    private volatile boolean cancelled;
    private volatile String persona;
    private final CountDownLatch accountInfo = new CountDownLatch(1);

    public SteamTicketLogin(SteamLogin login, File ticketFile, File statsFile,
                            java.util.function.BooleanSupplier gameRunning, Listener listener) {
        this.login = login;
        this.ticketFile = ticketFile;
        this.statsFile = statsFile;
        this.gameRunning = gameRunning;
        this.listener = listener;
    }

    /** Stops waiting (the player chose to play without crossplay): no ticket, Steam disconnects. */
    public void cancel() {
        cancelled = true;
        running = false;
    }

    @Override
    public void run() {
        try {
            steamClient = new SteamClient();
            // The ticket handler must be there before the logon: the game connect tokens a session
            // ticket is built from arrive with it.
            if (steamClient.getHandler(SteamAuthTicket.class) == null) steamClient.addHandler(new SteamAuthTicket());
            if (statsFile != null) SteamStatsSync.prepare(steamClient);
            manager = new CallbackManager(steamClient);
            steamUser = steamClient.getHandler(SteamUser.class);
            manager.subscribe(ConnectedCallback.class, cb -> onConnected());
            manager.subscribe(DisconnectedCallback.class, cb -> {
                if (!started) fail("Steam: connection lost");
                running = false;
            });
            manager.subscribe(LoggedOnCallback.class, this::onLoggedOn);
            manager.subscribe(AccountInfoCallback.class, cb -> {
                persona = cb.getPersonaName();
                accountInfo.countDown();
            });
            running = true;
            listener.onProgress("connect");
            steamClient.connect();
            while (running) manager.runWaitCallbacks(1000L);
        } catch (Throwable t) {
            Log.e(TAG, "Steam sign-in crashed", t);
            fail(String.valueOf(t.getMessage()));
        } finally {
            try { if (steamClient != null) steamClient.disconnect(); } catch (Throwable ignored) {}
            Log.i(TAG, "Steam session closed");
        }
    }

    private void onConnected() {
        try {
            // A saved session logs on straight away; otherwise the password sign-in, approved in Steam
            // Mobile (the Steam Guard code prompt as a fallback), and with "Remember" a session to save.
            LogOnDetails lod = login.logOnDetails(steamClient, new SteamDownloadSpike.Listener() {
                @Override public CompletableFuture<String> requestSteamGuardCode(boolean wrong, String email) {
                    return listener.requestSteamGuardCode(wrong, email);
                }
                @Override public void onProgress(String message) { listener.onProgress("approve"); }
                @Override public void onDone(String message) {}
            }, 153);   // apart from the downloader's 149 and the cloud's 151
            if (cancelled) { running = false; return; }
            steamUser.logOn(lod);
        } catch (Throwable t) {
            fail(SteamLogin.authError(t));
            running = false;
        }
    }

    private void onLoggedOn(LoggedOnCallback cb) {
        if (cb.getResult() != EResult.OK) {
            fail(login.logonRejected(cb.getResult()));
            running = false;
            return;
        }
        String saved = login.logonSucceeded();   // "Remember": the session saved (or why not)
        if (saved != null) Log.i(TAG, saved);
        synchronized (this) {
            if (started) return;
            started = true;
        }
        new Thread(this::ticket, "SteamTicket").start();
    }

    private void ticket() {
        TicketInfo ticket = null;
        try {
            int sent = -1;
            String syncError = null;
            if (statsFile != null) {
                listener.onProgress("achievements");
                try {
                    sent = SteamStatsSync.sync(steamClient, statsFile);
                } catch (Throwable t) {
                    Log.w(TAG, "achievements sync failed", t);
                    syncError = String.valueOf(t.getMessage());
                }
            }
            if (cancelled) return;
            if (ticketFile == null) {
                accountInfo.await(5, TimeUnit.SECONDS);
                listener.onReady(new Result(steamClient.getSteamID().convertToUInt64(), persona, null, sent, syncError));
                holdForPlaytime(0L);
                return;
            }
            listener.onProgress("ticket");
            SteamAuthTicket tickets = steamClient.getHandler(SteamAuthTicket.class);
            ticket = tickets.getAuthSessionTicket(VALHEIM).get(30, TimeUnit.SECONDS);
            writeTicket(ticket.getTicket());
            accountInfo.await(5, TimeUnit.SECONDS);   // the name comes in its own message after the logon
            long steamId = steamClient.getSteamID().convertToUInt64();
            Log.i(TAG, "Steam ticket ready (" + ticket.getTicket().length + " bytes), session held "
                    + (HOLD_MS / 60000) + " min");
            if (cancelled) {
                ticketFile.delete();
                return;
            }
            listener.onReady(new Result(steamId, persona, ticketFile, sent, syncError));
            // Holding the session keeps the ticket valid while the game starts and logs in; with
            // playtime on, for the whole game.
            holdForPlaytime(HOLD_MS);
        } catch (Throwable t) {
            Log.e(TAG, "Steam ticket failed", t);
            if (ticketFile != null) ticketFile.delete();
            fail(String.valueOf(t.getMessage()));
        } finally {
            // Not ticket.close(): that would cancel the ticket at Steam while the game may still use it.
            running = false;
        }
    }

    /**
     * Keeps the session up for at least {@code minMs} (the crossplay ticket); with playtime on, also
     * while the game runs, marked as playing Valheim so Steam counts the time: it waits for the game's
     * process to appear, then for it to go. Ends early when the connection drops or on cancel.
     */
    private void holdForPlaytime(long minMs) throws InterruptedException {
        long start = System.currentTimeMillis();
        boolean playing = false;
        try {
            if (gameRunning != null && running && !cancelled) {
                SteamStatsSync.setPlaying(steamClient, true);
                playing = true;
                Log.i(TAG, "Steam playtime: playing Valheim");
                boolean seen = false;
                while (running && !cancelled && System.currentTimeMillis() - start < PLAY_MAX_MS) {
                    boolean up = gameRunning.getAsBoolean();
                    if (up) seen = true;
                    else if (seen || System.currentTimeMillis() - start > GAME_START_WAIT_MS) break;
                    Thread.sleep(5000);
                }
                Log.i(TAG, "Steam playtime: game ended after "
                        + ((System.currentTimeMillis() - start) / 60000) + " min"
                        + (running ? "" : " (connection lost)"));
            }
            while (running && !cancelled && System.currentTimeMillis() - start < minMs) Thread.sleep(1000);
        } finally {
            if (playing && running) {
                try { SteamStatsSync.setPlaying(steamClient, false); } catch (Throwable ignored) {}
            }
        }
    }

    private void writeTicket(byte[] ticket) throws IOException {
        File dir = ticketFile.getParentFile();
        if (dir != null && !dir.isDirectory() && !dir.mkdirs()) throw new IOException("cannot create " + dir);
        try (FileOutputStream out = new FileOutputStream(ticketFile)) {
            out.write(ticket);
        }
    }

    private void fail(String message) {
        if (cancelled) return;
        Log.w(TAG, "crossplay sign-in failed: " + message);
        listener.onFailed(message);
    }

    private class PushAuthenticator implements IAuthenticator {
        @Override public CompletableFuture<Boolean> acceptDeviceConfirmation() {
            return CompletableFuture.completedFuture(Boolean.TRUE);
        }
        @Override public CompletableFuture<String> getDeviceCode(boolean previousCodeWasIncorrect) {
            return listener.requestSteamGuardCode(previousCodeWasIncorrect, null);
        }
        @Override public CompletableFuture<String> getEmailCode(String email, boolean previousCodeWasIncorrect) {
            return listener.requestSteamGuardCode(previousCodeWasIncorrect, email);
        }
    }
}
