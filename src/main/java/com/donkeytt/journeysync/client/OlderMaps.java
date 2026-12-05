package com.donkeytt.journeysync.client;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;

import com.donkeytt.journeysync.JourneySync;
import com.donkeytt.journeysync.data.PixelMerge;
import com.donkeytt.journeysync.data.TileKey;
import com.donkeytt.journeysync.io.TileFiles;

/**
 * Map folders JourneyMap made for the same world under other server-list names.
 *
 * <p>
 * JourneyMap names a multiplayer cache folder after the server-list entry plus the world id that
 * JourneyMap Server sends, so renaming or re-adding the entry starts an empty folder and leaves the
 * old map behind. Before the first upload, JourneySync fills the current folder from those folders:
 * only the current map's transparent pixels are filled, so the current map always wins, and
 * waypoint files the current folder lacks are copied over. The filled tiles then flow into the
 * normal scan/upload path, and the older map shows up again locally.
 * </p>
 *
 * <p>
 * A merge needs the server's world id (sent by JourneyMap Server, which many servers don't run);
 * without one there is no reliable way to tell which sibling folders belong to this world, so
 * nothing is merged.
 * </p>
 */
final class OlderMaps {

    /** What a merge added to the current folder. */
    static final class Result {

        int folders;
        int tiles;
        int waypoints;
    }

    private OlderMaps() {}

    /**
     * Other folders for the same world id next to {@code worldDir}, most recently drawn first so
     * that where two older maps disagree the newer one fills the gap. Empty when JourneyMap didn't
     * use a world id for this folder (or the world id is unknown).
     */
    static List<File> find(File worldDir, String jmWorldId) {
        List<File> out = new ArrayList<File>();
        if (worldDir == null || jmWorldId == null || jmWorldId.isEmpty()) {
            return out;
        }
        String suffix = "_" + jmWorldId.replaceAll("\\W+", "~");
        if (!worldDir.getName()
            .endsWith(suffix)) {
            return out;
        }
        File parent = worldDir.getParentFile();
        if (parent == null) {
            return out;
        }
        File[] dirs = parent.listFiles(
            d -> d.isDirectory() && d.getName()
                .endsWith(suffix) && !d.equals(worldDir));
        if (dirs != null) {
            Collections.addAll(out, dirs);
        }
        final Map<File, Long> newest = new HashMap<File, Long>();
        for (File d : out) {
            newest.put(d, Long.valueOf(newestTile(d)));
        }
        out.sort(
            Comparator.comparingLong(
                (File d) -> newest.get(d)
                    .longValue())
                .reversed());
        return out;
    }

    private static long newestTile(File dir) {
        long newest = 0;
        for (File f : listTiles(dir)) {
            newest = Math.max(newest, f.lastModified());
        }
        return newest;
    }

    /**
     * Fills {@code into} from each of {@code folders}. Runs on the sync worker thread. The
     * {@code refresher} is called with every changed tile so the caller can merge the pixels into
     * JourneyMap's live image; it may be null.
     */
    static Result mergeAll(List<File> folders, File into, BiConsumer<TileKey, byte[]> refresher) {
        Result result = new Result();
        for (File from : folders) {
            try {
                result.tiles += mergeTiles(from, into, refresher);
                result.waypoints += copyWaypoints(from, into);
                result.folders++;
                JourneySync.LOG.info("Merged the older map folder {} into {}", from.getName(), into.getName());
            } catch (IOException e) {
                JourneySync.LOG.error("Failed merging the older map folder {}", from, e);
            }
        }
        return result;
    }

    /**
     * Fills the transparent pixels of {@code into}'s tiles from {@code from}'s, and copies tiles
     * {@code into} doesn't have. Returns how many tiles changed.
     */
    private static int mergeTiles(File from, File into, BiConsumer<TileKey, byte[]> refresher) throws IOException {
        int changed = 0;
        java.nio.file.Path base = from.toPath();
        TileFiles target = new TileFiles(into);
        for (File src : listTiles(from)) {
            String relPath = base.relativize(src.toPath())
                .toString()
                .replace('\\', '/');
            TileKey key = TileKey.parse(relPath);
            if (key == null) {
                continue; // not a tile this version syncs (e.g. the topo layer on newer JourneyMap)
            }
            byte[] older = Files.readAllBytes(src.toPath());
            File dst = target.resolve(key);
            byte[] merged;
            if (!dst.isFile()) {
                merged = older;
            } else {
                merged = PixelMerge.fillMissingPng(Files.readAllBytes(dst.toPath()), older);
                if (merged == null) {
                    continue; // current map already covers everything this older tile has
                }
            }
            target.writeAtomic(key, merged);
            if (refresher != null) {
                refresher.accept(key, merged);
            }
            changed++;
        }
        return changed;
    }

    /**
     * Copies waypoint files the current folder doesn't have. JourneyMap names them after the
     * waypoint's id, name and position, so the same waypoint in both folders is copied once.
     */
    private static int copyWaypoints(File from, File into) throws IOException {
        File[] files = new File(from, "waypoints").listFiles(
            f -> f.isFile() && f.getName()
                .endsWith(".json"));
        if (files == null) {
            return 0;
        }
        File target = new File(into, "waypoints");
        int copied = 0;
        for (File f : files) {
            File dst = new File(target, f.getName());
            if (dst.exists()) {
                continue;
            }
            TileFiles.writeAtomic(dst, Files.readAllBytes(f.toPath()));
            copied++;
        }
        return copied;
    }

    /** Every tile-shaped PNG under {@code dir}, recursively. */
    private static List<File> listTiles(File dir) {
        List<File> out = new ArrayList<File>();
        collectTiles(dir, out);
        return out;
    }

    private static void collectTiles(File dir, List<File> out) {
        File[] files = dir.listFiles();
        if (files == null) {
            return;
        }
        for (File f : files) {
            if (f.isDirectory()) {
                collectTiles(f, out);
                continue;
            }
            String name = f.getName();
            if (name.endsWith(".png") && !name.contains(".sync-conflict")) {
                out.add(f);
            }
        }
    }
}
