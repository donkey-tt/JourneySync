package com.donkeytt.journeysync.client;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Collections;
import java.util.concurrent.atomic.AtomicInteger;

import javax.imageio.ImageIO;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import com.donkeytt.journeysync.io.TileFiles;

public class OlderMapsTest {

    private static final String WORLD_ID = "621c6c34-9d02-48bc-a7ca-85c0b9d3377b";
    private static final String SUFFIX = "_621c6c34~9d02~48bc~a7ca~85c0b9d3377b";

    private File mp;

    @Before
    public void setUp() throws Exception {
        mp = Files.createTempDirectory("older-maps-test")
            .toFile();
    }

    @After
    public void tearDown() throws Exception {
        delete(mp);
    }

    private File folder(String name) {
        File f = new File(mp, name);
        assertTrue(f.mkdirs() || f.isDirectory());
        return f;
    }

    @Test
    public void findsOtherServerNamesForTheSameWorldOnly() {
        File current = folder("Minecraft~Server" + SUFFIX);
        File ggg = folder("GGG" + SUFFIX);
        folder("GGG");
        folder("Minecraft~Server");
        folder("Other_97f200c0~af21~4cff~8923~82604f465b68");

        assertEquals(Collections.singletonList(ggg), OlderMaps.find(current, WORLD_ID));
        assertTrue(
            OlderMaps.find(current, null)
                .isEmpty());
        // JourneyMap didn't use the world id for this folder, so there is nothing to match.
        assertTrue(
            OlderMaps.find(folder("Minecraft~Server"), WORLD_ID)
                .isEmpty());
    }

    @Test
    public void mergeFillsTilesAndCopiesMissingWaypoints() throws Exception {
        File current = folder("Minecraft~Server" + SUFFIX);
        File ggg = folder("GGG" + SUFFIX);

        BufferedImage mine = new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB);
        mine.setRGB(0, 0, 0xff000001);
        writePng(new File(current, "DIM0/day/0,0.png"), mine);

        BufferedImage old = new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB);
        old.setRGB(0, 0, 0xff0000aa); // the current map wins on conflicts
        old.setRGB(5, 5, 0xff0000bb); // current is transparent here: filled
        writePng(new File(ggg, "DIM0/day/0,0.png"), old);
        writePng(new File(ggg, "DIM-1/night/3,-2.png"), old); // tile the current folder lacks

        writeText(new File(current, "waypoints/Home_1,64,2.json"), "mine");
        writeText(new File(ggg, "waypoints/Home_1,64,2.json"), "old");
        writeText(new File(ggg, "waypoints/Mine_9,12,40.json"), "old");

        AtomicInteger refreshed = new AtomicInteger();
        OlderMaps.Result r = OlderMaps
            .mergeAll(OlderMaps.find(current, WORLD_ID), current, (key, png) -> refreshed.incrementAndGet());

        assertEquals(1, r.folders);
        assertEquals(2, r.tiles);
        assertEquals(1, r.waypoints);
        assertEquals(2, refreshed.get());
        int[] px = readPixels(new File(current, "DIM0/day/0,0.png"));
        assertEquals(0xff000001, px[0]);
        assertEquals(0xff0000bb, px[5 + 5 * 16]);
        assertTrue(new File(current, "DIM-1/night/3,-2.png").isFile());
        assertEquals("mine", readText(new File(current, "waypoints/Home_1,64,2.json")));
        assertEquals("old", readText(new File(current, "waypoints/Mine_9,12,40.json")));

        OlderMaps.Result again = OlderMaps.mergeAll(OlderMaps.find(current, WORLD_ID), current, null);
        assertEquals(0, again.tiles);
        assertEquals(0, again.waypoints);
    }

    @Test
    public void mergeSkipsTileKindsThisVersionDoesNotSync() throws Exception {
        File current = folder("Minecraft~Server" + SUFFIX);
        File ggg = folder("GGG" + SUFFIX);
        BufferedImage img = new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB);
        img.setRGB(1, 1, 0xff00ff00);
        writePng(new File(ggg, "DIM0/topo/1,1.png"), img);

        OlderMaps.Result r = OlderMaps.mergeAll(Collections.singletonList(ggg), current, null);
        assertEquals(0, r.tiles);
        assertTrue(!new File(current, "DIM0/topo/1,1.png").exists());
    }

    private static void writePng(File f, BufferedImage img) throws Exception {
        assertTrue(
            f.getParentFile()
                .mkdirs()
                || f.getParentFile()
                    .isDirectory());
        ImageIO.write(img, "png", f);
    }

    private static void writeText(File f, String text) throws Exception {
        TileFiles.writeAtomic(f, text.getBytes(StandardCharsets.UTF_8));
    }

    private static String readText(File f) throws Exception {
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }

    private static int[] readPixels(File f) throws Exception {
        BufferedImage img = ImageIO.read(f);
        return img.getRGB(0, 0, img.getWidth(), img.getHeight(), null, 0, img.getWidth());
    }

    private static void delete(File f) {
        File[] children = f.listFiles();
        if (children != null) {
            for (File child : children) {
                delete(child);
            }
        }
        f.delete();
    }
}
