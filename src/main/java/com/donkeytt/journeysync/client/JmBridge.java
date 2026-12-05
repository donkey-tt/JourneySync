package com.donkeytt.journeysync.client;

import java.io.File;
import java.lang.reflect.Method;

import net.minecraft.client.Minecraft;

import com.donkeytt.journeysync.JourneySync;

import cpw.mods.fml.common.Loader;

/**
 * Single choke point for all JourneyMap integration. Everything is reflective: JourneyMap is an
 * optional runtime dependency and this mod must load and degrade gracefully without it.
 *
 * <p>
 * Reflection targets verified against JourneyMap 1.7.10-5.2.10:
 * </p>
 * <ul>
 * <li>{@code journeymap.client.io.FileHandler.getJMWorldDir(Minecraft)} — current world's cache
 * directory</li>
 * <li>{@code RegionImageSet.getHolder(...)} → {@code ImageHolder.partialImageUpdate(...)} /
 * {@code finishPartialImageUpdates()} — merge a changed tile into JM's live image under its write
 * lock (falls back to {@code TextureImpl.setImage(...)})</li>
 * <li>{@code journeymap.client.waypoint.WaypointStore.instance().reset()} — force JM to re-scan
 * the waypoints directory</li>
 * <li>{@code JourneymapClient.getCurrentWorldId()} — the world id JourneyMap Server assigns, used
 * for the cache folder name and for finding older folders of the same world</li>
 * </ul>
 */
public final class JmBridge {

    private static boolean jmPresent;
    private static boolean resolved;
    private static Method getJMWorldDir;
    private static Object regionImageCache;
    private static Object waypointStore;
    private static Method waypointReset;

    // targeted single-tile texture refresh (day/night and cave vSlice layers alike)
    private static boolean tileRefreshResolved;
    private static Method mapTypeDay;
    private static Method mapTypeNight;
    private static Method mapTypeUnderground;
    private static Method regionCoordFromRegionPos;
    private static Method getRegionImageSet;
    private static Method getHolder;
    private static Method holderGetTexture;
    private static Method textureSetImage;
    /** Package-private in JourneyMap; null when unavailable (refreshTile then falls back to setImage). */
    private static Method holderPartialImageUpdate;
    private static Method holderFinishPartialImageUpdates;
    private static Method textureGetImage;

    private static long lastWaypointReset;

    // region re-render requests (repair tool: JM only re-renders chunks its task system decides to,
    // so damage predating the pixel-union pipeline can only be healed by explicitly queueing a
    // MapRegionTask for the affected region - the same task JM's own "automapping" feature uses)
    private static boolean remapResolved;
    private static Object jmClient;
    private static java.lang.reflect.Field taskControllerField;
    private static Method jmToggleTask;
    private static Method isTaskManagerEnabled;
    private static Class<?> mapRegionTaskManagerClass;
    private static Method regionCoordFromChunkPos;
    private static Method jmGetCurrentWorldId;

    private JmBridge() {}

    /** Cheap check; full resolution happens lazily on first use. */
    public static boolean isJourneyMapLoaded() {
        return Loader.isModLoaded("journeymap");
    }

    private static synchronized void resolve() {
        if (resolved) {
            return;
        }
        resolved = true;
        jmPresent = isJourneyMapLoaded();
        if (!jmPresent) {
            JourneySync.LOG.warn("JourneyMap not loaded - JourneySync client sync is disabled");
            return;
        }
        try {
            Class<?> fileHandler = Class.forName("journeymap.client.io.FileHandler");
            getJMWorldDir = fileHandler.getMethod("getJMWorldDir", Minecraft.class);
        } catch (Throwable t) {
            JourneySync.LOG.error("JourneyMap FileHandler.getJMWorldDir not found; cache dir detection degraded", t);
        }
        try {
            Class<?> cacheClass = Class.forName("journeymap.client.model.RegionImageCache");
            regionImageCache = cacheClass.getMethod("instance")
                .invoke(null);
        } catch (Throwable t) {
            JourneySync.LOG.error("JourneyMap RegionImageCache integration unavailable", t);
        }
        try {
            Class<?> storeClass = Class.forName("journeymap.client.waypoint.WaypointStore");
            waypointStore = storeClass.getMethod("instance")
                .invoke(null);
            waypointReset = storeClass.getMethod("reset");
        } catch (Throwable t) {
            JourneySync.LOG.error("JourneyMap WaypointStore integration unavailable", t);
        }
        try {
            Class<?> mapTypeClass = Class.forName("journeymap.client.model.MapType");
            mapTypeDay = mapTypeClass.getMethod("day", int.class);
            mapTypeNight = mapTypeClass.getMethod("night", int.class);
            mapTypeUnderground = mapTypeClass.getMethod("underground", Integer.class, int.class);
            Class<?> coordClass = Class.forName("journeymap.client.model.RegionCoord");
            regionCoordFromRegionPos = coordClass
                .getMethod("fromRegionPos", File.class, int.class, int.class, int.class);
            Class<?> cacheClass = Class.forName("journeymap.client.model.RegionImageCache");
            getRegionImageSet = cacheClass.getMethod("getRegionImageSet", coordClass);
            // getHolder is protected on the abstract ImageSet; only the concrete RegionImageSet
            // widens it to public.
            Class<?> regionImageSetClass = Class.forName("journeymap.client.model.RegionImageSet");
            getHolder = regionImageSetClass.getMethod("getHolder", mapTypeClass);
            Class<?> holderClass = Class.forName("journeymap.client.model.ImageHolder");
            holderGetTexture = holderClass.getMethod("getTexture");
            Class<?> textureClass = Class.forName("journeymap.client.render.texture.TextureImpl");
            textureSetImage = textureClass.getMethod("setImage", java.awt.image.BufferedImage.class, boolean.class);
            tileRefreshResolved = true;
        } catch (Throwable t) {
            JourneySync.LOG.error("JourneyMap targeted tile refresh unavailable", t);
        }
        try {
            // Package-private accessors used by JM's own chunk renderer. Running the update
            // through them takes JM's writeLock, so a synced tile lands in its master image
            // instead of racing the next flush.
            Class<?> holderClass = Class.forName("journeymap.client.model.ImageHolder");
            holderPartialImageUpdate = holderClass
                .getDeclaredMethod("partialImageUpdate", java.awt.image.BufferedImage.class, int.class, int.class);
            holderPartialImageUpdate.setAccessible(true);
            holderFinishPartialImageUpdates = holderClass.getDeclaredMethod("finishPartialImageUpdates");
            holderFinishPartialImageUpdates.setAccessible(true);
            textureGetImage = Class.forName("journeymap.client.render.texture.TextureImpl")
                .getMethod("getImage");
        } catch (Throwable t) {
            JourneySync.LOG
                .error("JourneyMap ImageHolder partial-update integration unavailable; using setImage fallback", t);
        }
        try {
            Class<?> jmClientClass = Class.forName("journeymap.client.JourneymapClient");
            jmClient = jmClientClass.getMethod("getInstance")
                .invoke(null);
            jmToggleTask = jmClientClass.getMethod("toggleTask", Class.class, boolean.class, Object.class);
            // The controller instance is created by JourneymapClient.startMapping() and nulled by
            // stopMapping() - long after any first resolve() and again on every world change - so
            // only the Field is resolved here; the instance is read fresh at each use.
            taskControllerField = jmClientClass.getDeclaredField("multithreadTaskController");
            taskControllerField.setAccessible(true);
            Class<?> taskControllerClass = Class.forName("journeymap.client.task.multi.TaskController");
            isTaskManagerEnabled = taskControllerClass.getMethod("isTaskManagerEnabled", Class.class);
            Class<?> mapTypeClass = Class.forName("journeymap.client.model.MapType");
            Class<?> coordClass = Class.forName("journeymap.client.model.RegionCoord");
            regionCoordFromChunkPos = coordClass
                .getMethod("fromChunkPos", File.class, mapTypeClass, int.class, int.class);
            mapRegionTaskManagerClass = Class.forName("journeymap.client.task.multi.MapRegionTask$Manager");
            remapResolved = true;
        } catch (Throwable t) {
            JourneySync.LOG
                .error("JourneyMap region re-render integration unavailable; the rerender command is disabled", t);
        }
        try {
            // The world id JourneyMap Server sends. JM appends it to the cache folder name and
            // migrates the folder when the packet arrives, which is why the folder must be
            // re-resolved after join (see ClientSyncManager.ensureJmDir).
            Class<?> jmClientClass = Class.forName("journeymap.client.JourneymapClient");
            if (jmClient == null) {
                jmClient = jmClientClass.getMethod("getInstance")
                    .invoke(null);
            }
            jmGetCurrentWorldId = jmClientClass.getMethod("getCurrentWorldId");
        } catch (Throwable t) {
            JourneySync.LOG.error("JourneyMap world id integration unavailable; older map folders will not merge", t);
        }
    }

    /**
     * The JourneyMap cache directory of the currently joined world, e.g.
     * {@code .minecraft/journeymap/data/mp/Minecraft_xxx}. Falls back to the only directory under
     * {@code journeymap/data/mp} when the reflective route is unavailable. Returns null when no
     * directory can be determined.
     */
    public static File getJMWorldDir() {
        resolve();
        if (getJMWorldDir != null) {
            try {
                File dir = (File) getJMWorldDir.invoke(null, Minecraft.getMinecraft());
                if (dir != null) {
                    return dir;
                }
            } catch (Throwable t) {
                if (ConfigDebugOnce.log("worlddir")) {
                    JourneySync.LOG.error("getJMWorldDir failed", t);
                }
            }
        }
        return fallbackMpDir();
    }

    private static File fallbackMpDir() {
        File data = new File(Minecraft.getMinecraft().mcDataDir, "journeymap/data/mp");
        File[] dirs = data.listFiles();
        if (dirs == null) {
            return null;
        }
        File best = null;
        for (File d : dirs) {
            if (!d.isDirectory()) {
                continue;
            }
            if (best == null || d.lastModified() > best.lastModified()) {
                best = d;
            }
        }
        return best;
    }

    /**
     * The world id JourneyMap Server sent for the current world, or null when the server didn't send
     * one (most servers don't run JourneyMap Server). JM appends the id to the multiplayer cache
     * folder name and migrates the folder when it arrives; JourneySync uses it both to follow that
     * move and to find older folders of the same world.
     */
    public static String getJMWorldId() {
        resolve();
        if (jmGetCurrentWorldId == null || jmClient == null) {
            return null;
        }
        try {
            return (String) jmGetCurrentWorldId.invoke(jmClient);
        } catch (Throwable t) {
            if (ConfigDebugOnce.log("worldid")) {
                JourneySync.LOG.error("Reading JourneymapClient.getCurrentWorldId failed", t);
            }
            return null;
        }
    }

    /**
     * Update a single tile's live image from freshly applied bytes, for surface (day/night) and
     * cave (vSlice) layers alike: the tile's kind is the directory name, which is exactly
     * {@code Integer.toString(vSlice)} for underground map types (RegionImageHandler.getImageDir).
     *
     * <p>
     * When JM's package-private {@code ImageHolder.partialImageUpdate}/{@code finishPartialImageUpdates}
     * are available, the server's new pixels are merged into JM's own master image under its write
     * lock - the same path its chunk renderer uses - so this is safe even while JM is actively
     * rendering the tile: the next flush persists the merged image instead of overwriting it. Only
     * pixels the master lacks are drawn (source-over with a transparent patch), so the update can
     * never replace newer local rendering. Falls back to {@code TextureImpl.setImage} when the
     * partial-update methods are unavailable.
     * </p>
     */
    public static boolean refreshTile(File worldDir, com.donkeytt.journeysync.data.TileKey key, byte[] png) {
        resolve();
        if (!tileRefreshResolved || worldDir == null) {
            return false;
        }
        try {
            Object mapType = mapTypeFor(key);
            Object coord = regionCoordFromRegionPos.invoke(null, worldDir, key.regionX, key.regionZ, key.dimension);
            Object set = getRegionImageSet.invoke(regionImageCache, coord);
            if (set == null) {
                return true; // not live in JM's cache; its next draw reads the file we wrote
            }
            Object holder = getHolder.invoke(set, mapType);
            if (holder == null) {
                return true; // this map type isn't cached for the region
            }
            Object texture = holderGetTexture.invoke(holder);
            if (texture == null) {
                return true; // no live texture; next draw builds from the file we wrote
            }
            java.awt.image.BufferedImage incoming = javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(png));
            if (incoming == null) {
                return false;
            }
            if (holderPartialImageUpdate == null || holderFinishPartialImageUpdates == null
                || textureGetImage == null) {
                textureSetImage.invoke(texture, incoming, true);
                return true;
            }
            java.awt.image.BufferedImage master = (java.awt.image.BufferedImage) textureGetImage.invoke(texture);
            if (master == null || master.getWidth() != incoming.getWidth()
                || master.getHeight() != incoming.getHeight()) {
                // No usable master to merge into; replace the whole image as before.
                textureSetImage.invoke(texture, incoming, true);
                return true;
            }
            java.awt.image.BufferedImage patch = coveragePatch(master, incoming);
            if (patch != null) {
                holderPartialImageUpdate.invoke(holder, patch, Integer.valueOf(0), Integer.valueOf(0));
                holderFinishPartialImageUpdates.invoke(holder);
            }
            return true;
        } catch (Throwable t) {
            if (ConfigDebugOnce.log("tilerefresh")) {
                JourneySync.LOG.error("Targeted tile refresh failed", t);
            }
            return false;
        }
    }

    /**
     * A transparent image holding only the pixels {@code incoming} has and the live master lacks.
     * Drawing it source-over adds coverage without touching pixels this client already rendered
     * (which may be newer than the server's copy and not uploaded yet). Returns null when the
     * master already covers everything the server sent.
     */
    private static java.awt.image.BufferedImage coveragePatch(java.awt.image.BufferedImage master,
        java.awt.image.BufferedImage incoming) {
        int width = incoming.getWidth();
        int height = incoming.getHeight();
        int[] in = incoming.getRGB(0, 0, width, height, null, 0, width);
        int[] base = master.getRGB(0, 0, width, height, null, 0, width);
        int[] add = new int[in.length];
        boolean any = false;
        for (int i = 0; i < add.length; i++) {
            // Unmapped tile pixels are transparent; only those may be filled in.
            if ((in[i] >>> 24) != 0 && (base[i] >>> 24) == 0) {
                add[i] = in[i];
                any = true;
            }
        }
        if (!any) {
            return null;
        }
        java.awt.image.BufferedImage patch = new java.awt.image.BufferedImage(
            width,
            height,
            java.awt.image.BufferedImage.TYPE_INT_ARGB);
        patch.setRGB(0, 0, width, height, add, 0, width);
        return patch;
    }

    /**
     * The JM MapType for a tile: "day"/"night" map to the surface factories, anything else is a
     * cave vSlice (TileKey's kind regex admits only those three shapes). MapType equality is
     * (name, vSlice, dimension), so the constructed type matches the holder key exactly.
     */
    private static Object mapTypeFor(com.donkeytt.journeysync.data.TileKey key) throws Exception {
        if ("day".equals(key.kind)) {
            return mapTypeDay.invoke(null, key.dimension);
        }
        if ("night".equals(key.kind)) {
            return mapTypeNight.invoke(null, key.dimension);
        }
        return mapTypeUnderground.invoke(null, Integer.valueOf(key.kind), key.dimension);
    }

    /** Force JM to re-scan the waypoints directory. */
    public static void resetWaypoints() {
        resolve();
        if (waypointReset == null) {
            return;
        }
        long now = System.currentTimeMillis();
        if (now - lastWaypointReset < 2_000) {
            return;
        }
        lastWaypointReset = now;
        try {
            waypointReset.invoke(waypointStore);
        } catch (Throwable t) {
            if (ConfigDebugOnce.log("waypoints")) {
                JourneySync.LOG.error("WaypointStore.reset failed", t);
            }
        }
    }

    /** Whether the region re-render integration resolved (the repair command needs it). */
    public static boolean isRegionRemapSupported() {
        resolve();
        return remapResolved;
    }

    /**
     * Whether the rerender pipeline can actually run right now: the integration resolved and JM's
     * task controller exists, i.e. mapping has started in the current world. Queued entries must
     * wait (not drop) while this is false - it flips late after world join and again after every
     * world change.
     */
    public static boolean isRegionRemapReady() {
        resolve();
        return remapResolved && taskController() != null;
    }

    /**
     * The live multithreadTaskController instance, or null before startMapping()/after
     * stopMapping(). Read fresh on every call: the instance is recreated per world.
     */
    private static Object taskController() {
        if (taskControllerField == null) {
            return null;
        }
        try {
            return taskControllerField.get(jmClient);
        } catch (Throwable t) {
            if (ConfigDebugOnce.log("remapcontroller")) {
                JourneySync.LOG.error("Reading JourneymapClient.multithreadTaskController failed", t);
            }
            return null;
        }
    }

    /**
     * Whether JM is currently running or has accepted a region remap task. JM ignores a new task
     * while one is enabled ("Task already enabled"), so callers must wait for the busy flag to
     * clear before queueing the next region.
     */
    public static boolean isRegionTaskBusy() {
        resolve();
        if (!remapResolved) {
            return false;
        }
        Object controller = taskController();
        if (controller == null) {
            return false;
        }
        try {
            return Boolean.TRUE.equals(isTaskManagerEnabled.invoke(controller, mapRegionTaskManagerClass));
        } catch (Throwable t) {
            if (ConfigDebugOnce.log("remapbusy")) {
                JourneySync.LOG.error("TaskController.isTaskManagerEnabled failed", t);
            }
            return false;
        }
    }

    /**
     * Ask JM to re-render the region (32x32 chunks) containing the given chunk, using the same
     * task its own automapping drives. Only loaded chunks are rendered; the caller is expected to
     * stand inside the affected area so the render is complete. The rewritten tile file is picked
     * up by the file watcher and folded into the pixel union like any other render.
     */
    public static boolean remapRegion(File worldDir, int dimension, int chunkX, int chunkZ, boolean night) {
        resolve();
        if (!remapResolved || worldDir == null || taskController() == null) {
            return false; // without a controller JM's toggleTask is a silent no-op
        }
        try {
            Object mapType = (night ? mapTypeNight : mapTypeDay).invoke(null, dimension);
            Object coord = regionCoordFromChunkPos.invoke(null, worldDir, mapType, chunkX, chunkZ);
            jmToggleTask.invoke(jmClient, mapRegionTaskManagerClass, true, coord);
            return true;
        } catch (Throwable t) {
            if (ConfigDebugOnce.log("remap")) {
                JourneySync.LOG.error("Region re-render request failed", t);
            }
            return false;
        }
    }

    /** Log each unique degradation once to avoid log spam. */
    private static final class ConfigDebugOnce {

        private static final java.util.Set<String> logged = java.util.Collections
            .synchronizedSet(new java.util.HashSet<String>());

        static boolean log(String key) {
            return logged.add(key);
        }
    }
}
