package com.donkeytt.journeysync;

import java.io.File;

import net.minecraftforge.common.config.Configuration;

/**
 * JourneySync configuration.
 */
public class Config {

    public static final String CATEGORY_GENERAL = "general";
    public static final String CATEGORY_TRANSFER = "transfer";

    // general
    public static boolean uploadEnabled = true;
    public static boolean downloadEnabled = true;
    public static boolean logDebug = false;
    /**
     * Group map/waypoint sync by GTNHLib team instead of server-wide. GTNHLib's login handler gives every teamless
     * player a personal team, so players must join the same team to share anything.
     */
    public static boolean syncByTeam = true;
    /** JourneyMap death waypoints ({@code type="Death"}) stay private to the player. */
    public static boolean shareDeathWaypoints = false;
    /**
     * On join, fill the current JourneyMap world folder from older folders JourneyMap made for the
     * same server world (renamed server entries), and copy waypoint files it lacks.
     */
    public static boolean mergeOlderMaps = true;
    // transfer
    /** 0 = unlimited */
    public static int rateLimitKBps = 0;
    public static int scanIntervalSeconds = 2;
    public static int chunkSizeBytes = 24 * 1024;
    public static int maxTileBytes = 32 * 1024 * 1024;
    /** 0 = upload as soon as a change is detected (no debounce) */
    public static int uploadSettleSeconds = 2;
    /** 0 = no cooldown between uploads of the same tile */
    public static int tileUploadCooldownSeconds = 60;

    public static void synchronizeConfiguration(File configFile) {
        Configuration configuration = new Configuration(configFile);

        uploadEnabled = configuration.getBoolean(
            "uploadEnabled",
            CATEGORY_GENERAL,
            uploadEnabled,
            "Upload locally rendered map tiles/waypoints to the server");
        downloadEnabled = configuration.getBoolean(
            "downloadEnabled",
            CATEGORY_GENERAL,
            downloadEnabled,
            "Download map tiles/waypoints shared by other players");
        logDebug = configuration.getBoolean("logDebug", CATEGORY_GENERAL, logDebug, "Verbose debug logging");
        syncByTeam = configuration.getBoolean(
            "syncByTeam",
            CATEGORY_GENERAL,
            syncByTeam,
            "Group map/waypoint sync by GTNHLib team instead of server-wide (requires GTNHLib;"
                + " GTNHLib puts every teamless player in a personal team at login, so players must"
                + " join the same /gtnhteam team to share)");
        shareDeathWaypoints = configuration.getBoolean(
            "shareDeathWaypoints",
            CATEGORY_GENERAL,
            shareDeathWaypoints,
            "Share JourneyMap death waypoints (type=Death) with the sync scope; false keeps them"
                + " private to the player");
        mergeOlderMaps = configuration.getBoolean(
            "mergeOlderMaps",
            CATEGORY_GENERAL,
            mergeOlderMaps,
            "On join, fill the current JourneyMap world folder from older folders JourneyMap made for"
                + " the same server world (renamed server entries), and copy waypoint files it lacks"
                + " (requires the server to run JourneyMap Server, which supplies the world id)");
        rateLimitKBps = configuration.getInt(
            "rateLimitKBps",
            CATEGORY_TRANSFER,
            rateLimitKBps,
            0,
            1024 * 1024,
            "Transfer rate limit in KB/s (0 = unlimited)");
        scanIntervalSeconds = configuration.getInt(
            "scanIntervalSeconds",
            CATEGORY_TRANSFER,
            scanIntervalSeconds,
            1,
            120,
            "How often the local JourneyMap cache is scanned for changes");
        chunkSizeBytes = configuration.getInt(
            "chunkSizeBytes",
            CATEGORY_TRANSFER,
            chunkSizeBytes,
            4 * 1024,
            28 * 1024,
            "Network chunk payload size in bytes (must stay below 32767)");
        maxTileBytes = configuration.getInt(
            "maxTileBytes",
            CATEGORY_TRANSFER,
            maxTileBytes,
            1024 * 1024,
            256 * 1024 * 1024,
            "Sanity limit for a single tile transfer");
        uploadSettleSeconds = configuration.getInt(
            "uploadSettleSeconds",
            CATEGORY_TRANSFER,
            uploadSettleSeconds,
            0,
            60,
            "Wait until a changed tile file has stayed unchanged this many seconds before uploading"
                + " (debounces re-renders while moving; 0 = off)");
        tileUploadCooldownSeconds = configuration.getInt(
            "tileUploadCooldownSeconds",
            CATEGORY_TRANSFER,
            tileUploadCooldownSeconds,
            0,
            3600,
            "After uploading a tile, wait this many seconds before uploading that tile again unless it"
                + " grew significantly (suppresses cosmetic re-render jitter; 0 = off)");

        if (configuration.hasChanged()) {
            configuration.save();
        }
    }
}
