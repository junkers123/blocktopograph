package com.mithrilmania.blocktopograph.map;

import com.litl.leveldb.Iterator;
import com.mithrilmania.blocktopograph.WorldData;
import com.mithrilmania.blocktopograph.chunk.ChunkTag;
import com.mithrilmania.blocktopograph.chunk.terrain.TerrainSubChunk;
import com.mithrilmania.blocktopograph.nbt.convert.DataConverter;
import com.mithrilmania.blocktopograph.nbt.tags.CompoundTag;
import com.mithrilmania.blocktopograph.nbt.tags.FloatTag;
import com.mithrilmania.blocktopograph.nbt.tags.IntTag;
import com.mithrilmania.blocktopograph.nbt.tags.ListTag;
import com.mithrilmania.blocktopograph.nbt.tags.StringTag;
import com.mithrilmania.blocktopograph.nbt.tags.Tag;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Search over the records actually stored in the world: mob spawners
 * (block entities), village candidates (clusters of villager / iron
 * golem entities, with nearby beds as support) and structure
 * candidates (clusters of characteristic blocks in the terrain, the
 * same heuristic style as the village search), via {@link #find};
 * and ores (block scan of the terrain) around the local player, via
 * {@link #findOres}. Only generated chunks can be found this way;
 * nothing is predicted from the seed.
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

    public enum OreKind {LAPIS, DIAMOND, EMERALD, QUARTZ}

    /** One ore kind: total count plus a capped list of positions. */
    public static final class OreGroup {
        public final OreKind kind;
        public int total;
        public final List<int[]> positions = new ArrayList<>(); // {x, y, z}

        OreGroup(OreKind kind) {
            this.kind = kind;
        }
    }

    public enum StructKind {OCEAN_MONUMENT, STRONGHOLD, WOODLAND_MANSION, DESERT_PYRAMID, OCEAN_RUINS, MINESHAFT}

    /** A structure candidate found by clustering characteristic blocks. */
    public static final class FoundStructure {
        public StructKind kind;
        public int centerX, centerZ;
        /** Main evidence count (indicator blocks; portal frames for strongholds). */
        public int evidence;
        /** Secondary evidence (TNT count for desert pyramids, else 0). */
        public int evidence2;
    }

    public static final class Result {
        public final List<Spawner> spawners = new ArrayList<>();
        public final List<Village> villages = new ArrayList<>();
        /** Non-empty ore groups, in OreKind order. */
        public final List<OreGroup> ores = new ArrayList<>();
        public final List<FoundStructure> structures = new ArrayList<>();
        public int scannedChunks;
        public int scannedSubChunks;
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
        List<int[]> subChunks = worldData.getSubChunkList(ChunkTag.TERRAIN, dimension);
        int total = bedChunks.size() + entityChunks.size() + subChunks.size();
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

        // Terrain scan for structure-indicator blocks. (Ores are a
        // separate, player-centred search: see findOres.)
        TerrainScan terrain = new TerrainScan();
        for (int[] s : subChunks) {
            scanSubChunk(worldData, s[0], s[1], s[2], dimension, terrain, false, true);
            if (progress != null && (++done % 16 == 0)) progress.onProgress(done, total);
        }
        if (progress != null) progress.onProgress(total, total);
        result.scannedChunks = bedChunks.size() + entityChunks.size();
        result.scannedSubChunks = subChunks.size();

        buildVillages(villagePoints, beds, result);
        buildStructures(terrain, result);
        return result;
    }

    /** Ore search radius around the player, in chunks (8 chunks = 128 blocks). */
    public static final int ORE_CHUNK_RADIUS = 8;

    /**
     * Ore-only search over the sub-chunks within {@link #ORE_CHUNK_RADIUS}
     * chunks of the given block position (the local player). Scanning the
     * whole world for ores is too slow, so the range is kept local.
     */
    public static Result findOres(WorldData worldData, Dimension dimension,
                                  int centerBlockX, int centerBlockZ, Progress progress)
            throws WorldData.WorldDBException, WorldData.WorldDBLoadException {
        Result result = new Result();
        int centerChunkX = Math.floorDiv(centerBlockX, 16);
        int centerChunkZ = Math.floorDiv(centerBlockZ, 16);
        int r = ORE_CHUNK_RADIUS;

        List<int[]> near = new ArrayList<>();
        for (int[] s : worldData.getSubChunkList(ChunkTag.TERRAIN, dimension)) {
            int dx = s[0] - centerChunkX, dz = s[1] - centerChunkZ;
            if (dx * dx + dz * dz <= r * r) near.add(s);
        }

        TerrainScan terrain = new TerrainScan();
        int done = 0;
        for (int[] s : near) {
            scanSubChunk(worldData, s[0], s[1], s[2], dimension, terrain, true, false);
            if (progress != null && (++done % 16 == 0)) progress.onProgress(done, near.size());
        }
        if (progress != null) progress.onProgress(near.size(), near.size());
        result.scannedSubChunks = near.size();
        buildOres(terrain, result);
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

    // ------------------------------------------------------------------
    // Terrain scan: ores and structure-indicator blocks.
    //
    // Blocks are identified by their Bedrock palette name (the "name"
    // NBT string of each palette entry, e.g. "minecraft:diamond_ore"),
    // with the "minecraft:" prefix stripped. A sub-chunk's block grid is
    // only walked when its palette contains at least one target name.
    // ------------------------------------------------------------------

    private static final int M_ORE_LAPIS = 1;
    private static final int M_ORE_DIAMOND = 1 << 1;
    private static final int M_ORE_EMERALD = 1 << 2;
    private static final int M_ORE_QUARTZ = 1 << 3;
    private static final int M_MONUMENT = 1 << 4;
    private static final int M_STRONGHOLD_FRAME = 1 << 5;
    private static final int M_MANSION = 1 << 6;
    private static final int M_MANSION_HARD = 1 << 7; // bookshelf / carpet / dark-oak planks
    private static final int M_PYRAMID_SAND = 1 << 8;
    private static final int M_PYRAMID_TNT = 1 << 9;
    private static final int M_RUINS = 1 << 10;
    private static final int M_MINESHAFT = 1 << 11;
    private static final int M_ORES = M_ORE_LAPIS | M_ORE_DIAMOND | M_ORE_EMERALD | M_ORE_QUARTZ;
    private static final int M_STRUCTS = M_MONUMENT | M_STRONGHOLD_FRAME | M_MANSION | M_MANSION_HARD
            | M_PYRAMID_SAND | M_PYRAMID_TNT | M_RUINS | M_MINESHAFT;
    private static final int M_ANY = M_ORES | M_STRUCTS;

    /** Max ore positions kept per kind (the total count is always exact). */
    private static final int ORE_POSITION_CAP = 300;

    /** Classifies a palette block name (prefix already stripped) into target bits. */
    private static int nameMask(String name) {
        switch (name) {
            case "lapis_ore":
            case "deepslate_lapis_ore":
                return M_ORE_LAPIS;
            case "diamond_ore":
            case "deepslate_diamond_ore":
                return M_ORE_DIAMOND;
            case "emerald_ore":
            case "deepslate_emerald_ore":
                return M_ORE_EMERALD;
            case "quartz_ore":
                return M_ORE_QUARTZ;
            case "prismarine":
            case "prismarine_bricks":
            case "dark_prismarine":
            case "sea_lantern":
                return M_MONUMENT;
            case "end_portal_frame":
                return M_STRONGHOLD_FRAME;
            case "bookshelf":
                return M_MANSION | M_MANSION_HARD;
            case "tnt":
                return M_PYRAMID_TNT;
            case "stonebrick": // legacy Bedrock name for stone bricks
                return M_RUINS;
            case "rail":
            case "golden_rail":
            case "detector_rail":
            case "activator_rail":
            case "web": // Bedrock name for cobweb
            case "cobweb":
                return M_MINESHAFT;
            default:
                break;
        }
        if (name.contains("sandstone")) return M_PYRAMID_SAND;
        if (name.contains("stone_bricks")) return M_RUINS;
        // Moss carpets grow naturally in bulk (lush caves, pale gardens)
        // and must not count as mansion furniture.
        if ((name.endsWith("_carpet") || name.equals("carpet")) && !name.contains("moss"))
            return M_MANSION | M_MANSION_HARD;
        // Only worked dark-oak wood counts; leaves are just forest.
        if (name.contains("dark_oak") && (name.endsWith("_planks")
                || name.endsWith("_log") || name.endsWith("_wood"))) {
            return name.endsWith("_planks") ? (M_MANSION | M_MANSION_HARD) : M_MANSION;
        }
        return 0;
    }

    private static String bareName(String fullName) {
        int colon = fullName.indexOf(':');
        return colon >= 0 ? fullName.substring(colon + 1) : fullName;
    }

    /** Per-chunk structure evidence accumulated over its sub-chunks. */
    private static final class ChunkEvidence {
        long sumX, sumY, sumZ;
        int blocks; // blocks contributing to the sums (pyramid sandstone + TNT)
        int monument, mansion, mansionHard, pyramidSand, pyramidTnt, ruins, mineshaft;
        int ruinsBlocks;
        long ruinsSumY;
    }

    private static final class TerrainScan {
        final OreGroup[] oreGroups = {
                new OreGroup(OreKind.LAPIS), new OreGroup(OreKind.DIAMOND),
                new OreGroup(OreKind.EMERALD), new OreGroup(OreKind.QUARTZ)};
        final Map<Long, ChunkEvidence> byChunk = new HashMap<>();
        final List<int[]> portalFrames = new ArrayList<>(); // {x, y, z}
    }

    private static void scanSubChunk(WorldData worldData, int cx, int cz, int subIndex,
                                     Dimension dimension, TerrainScan scan,
                                     boolean wantOres, boolean wantStructures) {
        try {
            byte[] raw = worldData.getChunkData(cx, cz, ChunkTag.TERRAIN, dimension,
                    (byte) subIndex, true);
            if (raw == null || raw.length == 0) return;
            TerrainSubChunk sub = TerrainSubChunk.create(raw);
            if (sub == null || sub.isError()) return;

            int wanted = (wantOres ? M_ORES : 0) | (wantStructures ? M_STRUCTS : 0);
            Set<String> palette = sub.getPaletteBlockNames(0);
            if (palette.isEmpty()) return;
            Map<String, Integer> masks = new HashMap<>();
            int union = 0;
            for (String full : palette) {
                int m = nameMask(bareName(full)) & wanted;
                if (m != 0) {
                    masks.put(full, m);
                    union |= m;
                }
            }
            if (union == 0) return; // Nothing we look for can be in this sub-chunk.

            ChunkEvidence ev = null;
            int baseX = cx * 16, baseY = subIndex * 16, baseZ = cz * 16;
            for (int x = 0; x < 16; x++) {
                for (int y = 0; y < 16; y++) {
                    for (int z = 0; z < 16; z++) {
                        String name = sub.getBlock(x, y, z, 0).getName();
                        if (name == null) continue;
                        Integer maskBox = masks.get(name);
                        if (maskBox == null) continue;
                        int mask = maskBox;
                        int wx = baseX + x, wy = baseY + y, wz = baseZ + z;
                        if ((mask & M_ORE_LAPIS) != 0) addOre(scan.oreGroups[0], wx, wy, wz);
                        if ((mask & M_ORE_DIAMOND) != 0) addOre(scan.oreGroups[1], wx, wy, wz);
                        if ((mask & M_ORE_EMERALD) != 0) addOre(scan.oreGroups[2], wx, wy, wz);
                        if ((mask & M_ORE_QUARTZ) != 0) addOre(scan.oreGroups[3], wx, wy, wz);
                        if ((mask & M_STRONGHOLD_FRAME) != 0)
                            scan.portalFrames.add(new int[]{wx, wy, wz});
                        int evMask = mask & (M_MONUMENT | M_MANSION | M_MANSION_HARD
                                | M_PYRAMID_SAND | M_PYRAMID_TNT | M_RUINS | M_MINESHAFT);
                        if (evMask != 0) {
                            if (ev == null) {
                                long key = ((long) cx << 32) | (cz & 0xffffffffL);
                                ev = scan.byChunk.get(key);
                                if (ev == null) {
                                    ev = new ChunkEvidence();
                                    scan.byChunk.put(key, ev);
                                }
                            }
                            if ((evMask & M_MONUMENT) != 0) ev.monument++;
                            if ((evMask & M_MANSION) != 0) ev.mansion++;
                            if ((evMask & M_MANSION_HARD) != 0) ev.mansionHard++;
                            if ((evMask & M_PYRAMID_SAND) != 0) {
                                ev.pyramidSand++;
                                ev.sumX += wx; ev.sumY += wy; ev.sumZ += wz; ev.blocks++;
                            }
                            if ((evMask & M_PYRAMID_TNT) != 0) {
                                ev.pyramidTnt++;
                                ev.sumX += wx; ev.sumY += wy; ev.sumZ += wz; ev.blocks++;
                            }
                            if ((evMask & M_RUINS) != 0) {
                                ev.ruins++;
                                ev.ruinsBlocks++;
                                ev.ruinsSumY += wy;
                            }
                            if ((evMask & M_MINESHAFT) != 0) ev.mineshaft++;
                        }
                    }
                }
            }
        } catch (Exception ignored) {
            // A single unreadable sub-chunk must not abort the whole search.
        }
    }

    private static void addOre(OreGroup group, int x, int y, int z) {
        group.total++;
        if (group.positions.size() < ORE_POSITION_CAP)
            group.positions.add(new int[]{x, y, z});
    }

    private static void buildOres(TerrainScan scan, Result result) {
        for (OreGroup g : scan.oreGroups) {
            if (g.total > 0) result.ores.add(g);
        }
    }

    /** One clusterable evidence point: a chunk's indicator blocks, pre-averaged. */
    private static final class EvPoint {
        double x, z;      // weighted centre of the chunk's indicator blocks
        int weight;       // main indicator count
        int aux1, aux2;   // mansion: hard count; pyramid: aux1 = TNT, aux2 = sandstone
        double avgY;      // ruins: mean Y of the indicator blocks
    }

    /** Greedy clustering around a running weighted centre (village-style). */
    private static final class Cluster {
        double sumX, sumZ;
        int weight, aux1, aux2;
        double sumYTimesW;

        double centreX() { return sumX / weight; }
        double centreZ() { return sumZ / weight; }
    }

    private static List<Cluster> clusterPoints(List<EvPoint> points, double radius) {
        List<Cluster> clusters = new ArrayList<>();
        for (EvPoint p : points) {
            Cluster hit = null;
            for (Cluster c : clusters) {
                double dx = p.x - c.centreX(), dz = p.z - c.centreZ();
                if (dx * dx + dz * dz <= radius * radius) {
                    hit = c;
                    break;
                }
            }
            if (hit == null) {
                hit = new Cluster();
                clusters.add(hit);
            }
            hit.sumX += p.x * p.weight;
            hit.sumZ += p.z * p.weight;
            hit.weight += p.weight;
            hit.aux1 += p.aux1;
            hit.aux2 += p.aux2;
            hit.sumYTimesW += p.avgY * p.weight;
        }
        return clusters;
    }

    private static void buildStructures(TerrainScan scan, Result result) {
        // Strongholds first: an end portal frame is a decisive indicator,
        // and ruins detection below excludes areas near a stronghold.
        List<FoundStructure> strongholds = new ArrayList<>();
        {
            List<EvPoint> points = new ArrayList<>();
            for (int[] f : scan.portalFrames) {
                EvPoint p = new EvPoint();
                p.x = f[0];
                p.z = f[2];
                p.weight = 1;
                points.add(p);
            }
            for (Cluster c : clusterPoints(points, 32.0)) {
                FoundStructure s = new FoundStructure();
                s.kind = StructKind.STRONGHOLD;
                s.centerX = (int) Math.round(c.centreX());
                s.centerZ = (int) Math.round(c.centreZ());
                s.evidence = c.weight;
                strongholds.add(s);
            }
        }
        result.structures.addAll(strongholds);

        List<EvPoint> monument = new ArrayList<>(), mansion = new ArrayList<>(),
                pyramid = new ArrayList<>(), ruins = new ArrayList<>(), mineshaft = new ArrayList<>();
        for (Map.Entry<Long, ChunkEvidence> e : scan.byChunk.entrySet()) {
            long key = e.getKey();
            int cx = (int) (key >> 32), cz = (int) key;
            ChunkEvidence ev = e.getValue();
            double chunkCX = cx * 16 + 8, chunkCZ = cz * 16 + 8;
            if (ev.monument > 0) {
                EvPoint p = new EvPoint();
                p.x = chunkCX; p.z = chunkCZ; p.weight = ev.monument;
                monument.add(p);
            }
            if (ev.mansion > 0) {
                EvPoint p = new EvPoint();
                p.x = chunkCX; p.z = chunkCZ; p.weight = ev.mansion; p.aux1 = ev.mansionHard;
                p.aux2 = ev.mansion - ev.mansionHard; // dark-oak wood (soft evidence)
                mansion.add(p);
            }
            if (ev.blocks > 0) {
                EvPoint p = new EvPoint();
                p.x = ev.sumX / (double) ev.blocks;
                p.z = ev.sumZ / (double) ev.blocks;
                p.weight = ev.blocks;
                p.aux1 = ev.pyramidTnt;
                p.aux2 = ev.pyramidSand;
                pyramid.add(p);
            }
            if (ev.ruins > 0) {
                EvPoint p = new EvPoint();
                p.x = chunkCX; p.z = chunkCZ; p.weight = ev.ruins;
                p.avgY = ev.ruinsSumY / (double) ev.ruinsBlocks;
                ruins.add(p);
            }
            if (ev.mineshaft > 0) {
                EvPoint p = new EvPoint();
                p.x = chunkCX; p.z = chunkCZ; p.weight = ev.mineshaft;
                mineshaft.add(p);
            }
        }

        for (Cluster c : clusterPoints(monument, 64.0)) {
            if (c.weight < 100) continue; // A monument holds thousands of prismarine blocks.
            result.structures.add(found(StructKind.OCEAN_MONUMENT, c, c.weight, 0));
        }
        for (Cluster c : clusterPoints(mansion, 64.0)) {
            // Dark-oak forest alone must not qualify: require furniture-like
            // blocks (bookshelf / carpet / dark-oak planks) on top of bulk,
            // and real dark-oak wood bulk (a stronghold library has the
            // bookshelves but no dark-oak wood, so it is filtered out here).
            if (c.weight < 60 || c.aux1 < 10 || c.aux2 < 20) continue;
            result.structures.add(found(StructKind.WOODLAND_MANSION, c, c.weight, 0));
        }
        for (Cluster c : clusterPoints(pyramid, 48.0)) {
            // The trapped chest room is decisive: TNT plus sandstone bulk.
            if (c.aux1 < 1 || c.aux2 < 30) continue;
            result.structures.add(found(StructKind.DESERT_PYRAMID, c, c.aux2, c.aux1));
        }
        for (Cluster c : clusterPoints(ruins, 48.0)) {
            if (c.weight < 25) continue;
            double avgY = c.sumYTimesW / c.weight;
            // Ocean ruins sit on the sea floor (roughly Y 40..62). Stone
            // bricks far below that are a stronghold, not ruins.
            if (avgY < 40 || avgY > 62) continue;
            boolean nearStronghold = false;
            for (FoundStructure s : strongholds) {
                double dx = c.centreX() - s.centerX, dz = c.centreZ() - s.centerZ;
                if (dx * dx + dz * dz <= 96.0 * 96.0) {
                    nearStronghold = true;
                    break;
                }
            }
            if (nearStronghold) continue; // Probably the stronghold's own stone bricks.
            result.structures.add(found(StructKind.OCEAN_RUINS, c, c.weight, 0));
        }
        for (Cluster c : clusterPoints(mineshaft, 64.0)) {
            if (c.weight < 12) continue; // Rails and webs in bulk only occur in mineshafts.
            result.structures.add(found(StructKind.MINESHAFT, c, c.weight, 0));
        }
    }

    private static FoundStructure found(StructKind kind, Cluster c, int evidence, int evidence2) {
        FoundStructure s = new FoundStructure();
        s.kind = kind;
        s.centerX = (int) Math.round(c.centreX());
        s.centerZ = (int) Math.round(c.centreZ());
        s.evidence = evidence;
        s.evidence2 = evidence2;
        return s;
    }

    private static Integer intChild(CompoundTag tag, String key) {
        Tag t = tag.getChildTagByKey(key);
        return (t instanceof IntTag) ? ((IntTag) t).getValue() : null;
    }
}
