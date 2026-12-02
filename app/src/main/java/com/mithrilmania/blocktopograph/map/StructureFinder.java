package com.mithrilmania.blocktopograph.map;

import com.litl.leveldb.Iterator;
import com.mithrilmania.blocktopograph.WorldData;
import com.mithrilmania.blocktopograph.chunk.ChunkTag;
import com.mithrilmania.blocktopograph.nbt.convert.DataConverter;
import com.mithrilmania.blocktopograph.nbt.tags.CompoundTag;
import com.mithrilmania.blocktopograph.nbt.tags.FloatTag;
import com.mithrilmania.blocktopograph.nbt.tags.IntTag;
import com.mithrilmania.blocktopograph.nbt.tags.ListTag;
import com.mithrilmania.blocktopograph.nbt.tags.StringTag;
import com.mithrilmania.blocktopograph.nbt.tags.Tag;

import java.util.ArrayList;
import java.util.List;

/**
 * Whole-world search over the records actually stored in the world:
 * mob spawners (block entities) and village candidates (clusters of
 * villager / iron golem entities, with nearby beds as support).
 * Only generated chunks can be found this way; nothing is predicted
 * from the seed.
 */
public final class StructureFinder {

    public static final class Spawner {
        public final int x, y, z;
        public final String entityId;

        Spawner(int x, int y, int z, String entityId) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.entityId = entityId;
        }
    }

    public static final class Village {
        public int centerX, centerZ;
        public int villagers;
        public int golems;
        public int beds;
    }

    public static final class Result {
        public final List<Spawner> spawners = new ArrayList<>();
        public final List<Village> villages = new ArrayList<>();
        public int scannedChunks;
    }

    public interface Progress {
        void onProgress(int done, int total);
    }

    /** Villagers/golems within this horizontal distance join one cluster. */
    private static final double CLUSTER_RADIUS = 64.0;
    /** Beds within this distance of a village centre count as its beds. */
    private static final double BED_RADIUS = 80.0;

    private StructureFinder() {
    }

    public static Result find(WorldData worldData, Dimension dimension, Progress progress)
            throws WorldData.WorldDBException, WorldData.WorldDBLoadException {
        Result result = new Result();

        List<int[]> bedChunks = worldData.getChunkCoordsWithData(ChunkTag.BLOCK_ENTITY, dimension);
        List<int[]> entityChunks = worldData.getChunkCoordsWithData(ChunkTag.ENTITY, dimension);
        int total = bedChunks.size() + entityChunks.size();
        int done = 0;

        List<int[]> beds = new ArrayList<>();
        for (int[] c : bedChunks) {
            scanBlockEntities(worldData, c[0], c[1], dimension, result, beds);
            if (progress != null && (++done % 16 == 0)) progress.onProgress(done, total);
        }

        List<float[]> villagePoints = new ArrayList<>(); // {x, z, isGolem}
        for (int[] c : entityChunks) {
            scanEntities(worldData, c[0], c[1], dimension, villagePoints);
            if (progress != null && (++done % 16 == 0)) progress.onProgress(done, total);
        }
        // Current worlds store entities as "actorprefix" records instead of
        // per-chunk entity data (0x32 is empty), so scan those too.
        scanActors(worldData, dimension, villagePoints);
        if (progress != null) progress.onProgress(total, total);
        result.scannedChunks = total;

        buildVillages(villagePoints, beds, result);
        return result;
    }

    private static void scanBlockEntities(WorldData worldData, int cx, int cz, Dimension dimension,
                                          Result result, List<int[]> beds) {
        try {
            byte[] data = worldData.getChunkData(cx, cz, ChunkTag.BLOCK_ENTITY, dimension);
            if (data == null || data.length == 0) return;
            for (Tag tag : DataConverter.read(data)) {
                if (!(tag instanceof CompoundTag)) continue;
                CompoundTag be = (CompoundTag) tag;
                Tag idTag = be.getChildTagByKey("id");
                if (!(idTag instanceof StringTag)) continue;
                String id = ((StringTag) idTag).getValue();
                if (id == null) continue;
                Integer x = intChild(be, "x"), y = intChild(be, "y"), z = intChild(be, "z");
                if (x == null || y == null || z == null) continue;
                if ("MobSpawner".equals(id)) {
                    String mob = "";
                    Tag e = be.getChildTagByKey("EntityIdentifier");
                    if (e instanceof StringTag && ((StringTag) e).getValue() != null)
                        mob = ((StringTag) e).getValue();
                    result.spawners.add(new Spawner(x, y, z, mob));
                } else if ("Bed".equals(id)) {
                    beds.add(new int[]{x, z});
                }
            }
        } catch (Exception ignored) {
            // A single unreadable record must not abort the whole search.
        }
    }

    private static void scanEntities(WorldData worldData, int cx, int cz, Dimension dimension,
                                     List<float[]> villagePoints) {
        try {
            byte[] data = worldData.getChunkData(cx, cz, ChunkTag.ENTITY, dimension);
            if (data == null || data.length == 0) return;
            for (Tag tag : DataConverter.read(data)) {
                if (!(tag instanceof CompoundTag)) continue;
                CompoundTag e = (CompoundTag) tag;
                Tag idTag = e.getChildTagByKey("identifier");
                if (!(idTag instanceof StringTag)) continue;
                String identifier = ((StringTag) idTag).getValue();
                if (identifier == null) continue;
                boolean villager = identifier.contains("villager")
                        && !identifier.contains("zombie");
                boolean golem = identifier.equals("minecraft:iron_golem");
                if (!villager && !golem) continue;
                Tag posTag = e.getChildTagByKey("Pos");
                if (!(posTag instanceof ListTag)) continue;
                List<Tag> pos = ((ListTag) posTag).getValue();
                if (pos == null || pos.size() < 3) continue;
                if (!(pos.get(0) instanceof FloatTag) || !(pos.get(2) instanceof FloatTag)) continue;
                float x = ((FloatTag) pos.get(0)).getValue();
                float z = ((FloatTag) pos.get(2)).getValue();
                villagePoints.add(new float[]{x, z, golem ? 1f : 0f});
            }
        } catch (Exception ignored) {
            // See scanBlockEntities.
        }
    }

    /**
     * Scan the standalone "actorprefix" entity records (the only place
     * current Bedrock worlds store entities) for villagers and iron golems.
     */
    private static void scanActors(WorldData worldData, Dimension dimension,
                                   List<float[]> villagePoints) {
        if (worldData.db == null) return;
        Iterator it = null;
        try {
            byte[] prefix = "actorprefix".getBytes("UTF-8");
            it = worldData.db.iterator();
            for (it.seek(prefix); it.isValid(); it.next()) {
                byte[] key = it.getKey();
                if (key == null || key.length < prefix.length) break;
                boolean match = true;
                for (int i = 0; i < prefix.length; i++) {
                    if (key[i] != prefix[i]) { match = false; break; }
                }
                if (!match) break;

                byte[] value = it.getValue();
                if (value == null || value.length == 0) continue;
                List<Tag> tags;
                try {
                    tags = DataConverter.read(value);
                } catch (Exception ex) {
                    continue;
                }
                if (tags == null) continue;

                for (Tag tag : tags) {
                    if (!(tag instanceof CompoundTag)) continue;
                    CompoundTag e = (CompoundTag) tag;

                    Tag dimTag = e.getChildTagByKey("DimensionId");
                    if (dimTag instanceof IntTag && ((IntTag) dimTag).getValue() != null
                            && ((IntTag) dimTag).getValue() != dimension.id) continue;

                    Tag idTag = e.getChildTagByKey("identifier");
                    if (!(idTag instanceof StringTag)) continue;
                    String identifier = ((StringTag) idTag).getValue();
                    if (identifier == null) continue;
                    boolean villager = identifier.contains("villager")
                            && !identifier.contains("zombie");
                    boolean golem = identifier.equals("minecraft:iron_golem");
                    if (!villager && !golem) continue;

                    Tag posTag = e.getChildTagByKey("Pos");
                    if (!(posTag instanceof ListTag)) continue;
                    List<Tag> pos = ((ListTag) posTag).getValue();
                    if (pos == null || pos.size() < 3) continue;
                    if (!(pos.get(0) instanceof FloatTag) || !(pos.get(2) instanceof FloatTag)) continue;
                    float x = ((FloatTag) pos.get(0)).getValue();
                    float z = ((FloatTag) pos.get(2)).getValue();
                    villagePoints.add(new float[]{x, z, golem ? 1f : 0f});
                }
            }
        } catch (Exception ignored) {
            // See scanBlockEntities.
        } finally {
            if (it != null) {
                try { it.close(); } catch (Exception ignored) {
                }
            }
        }
    }

    private static void buildVillages(List<float[]> points, List<int[]> beds, Result result) {
        // Greedy clustering around a running centre.
        List<double[]> centres = new ArrayList<>(); // {sumX, sumZ, count}
        List<Village> villages = new ArrayList<>();
        for (float[] p : points) {
            Village hit = null;
            double[] hitCentre = null;
            for (int i = 0; i < villages.size(); i++) {
                double[] c = centres.get(i);
                double cx = c[0] / c[2], cz = c[1] / c[2];
                double dx = p[0] - cx, dz = p[1] - cz;
                if (dx * dx + dz * dz <= CLUSTER_RADIUS * CLUSTER_RADIUS) {
                    hit = villages.get(i);
                    hitCentre = c;
                    break;
                }
            }
            if (hit == null) {
                hit = new Village();
                villages.add(hit);
                hitCentre = new double[]{0, 0, 0};
                centres.add(hitCentre);
            }
            hitCentre[0] += p[0];
            hitCentre[1] += p[1];
            hitCentre[2] += 1;
            if (p[2] > 0.5f) hit.golems++; else hit.villagers++;
        }
        for (int i = 0; i < villages.size(); i++) {
            Village v = villages.get(i);
            if (v.villagers < 2) continue; // A lone villager is not a village.
            double[] c = centres.get(i);
            v.centerX = (int) Math.round(c[0] / c[2]);
            v.centerZ = (int) Math.round(c[1] / c[2]);
            int bedCount = 0;
            for (int[] b : beds) {
                double dx = b[0] - v.centerX, dz = b[1] - v.centerZ;
                if (dx * dx + dz * dz <= BED_RADIUS * BED_RADIUS) bedCount++;
            }
            v.beds = bedCount;
            result.villages.add(v);
        }
    }

    private static Integer intChild(CompoundTag tag, String key) {
        Tag t = tag.getChildTagByKey(key);
        return (t instanceof IntTag) ? ((IntTag) t).getValue() : null;
    }
}
