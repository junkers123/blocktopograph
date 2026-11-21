package com.mithrilmania.blocktopograph.chunk;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.mithrilmania.blocktopograph.BuildConfig;
import com.mithrilmania.blocktopograph.Log;
import com.mithrilmania.blocktopograph.WorldData;
import com.mithrilmania.blocktopograph.block.Block;
import com.mithrilmania.blocktopograph.block.BlockTemplate;
import com.mithrilmania.blocktopograph.block.BlockTemplates;
import com.mithrilmania.blocktopograph.block.OldBlock;
import com.mithrilmania.blocktopograph.block.KnownBlockRepr;
import com.mithrilmania.blocktopograph.chunk.terrain.TerrainSubChunk;
import com.mithrilmania.blocktopograph.map.Biome;
import com.mithrilmania.blocktopograph.map.Dimension;
import com.mithrilmania.blocktopograph.util.ColorUtil;
import com.mithrilmania.blocktopograph.util.Noise;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

public final class BedrockChunk extends Chunk {

    private static final int POS_HEIGHTMAP = 0;
    private static final int POS_BIOME_DATA = 0x200;
    public static final int DATA2D_LENGTH = 0x300;

    private boolean mHasBlockLight;
    private final boolean[] mDirtyList;
    private final boolean[] mVoidList;
    private final boolean[] mErrorList;
    private boolean mIs2dDirty;
    private final TerrainSubChunk[] mTerrainSubChunks;
    private volatile ByteBuffer data2D;

    // Since MCPE 1.18 the overworld spans y -64..320: 24 sub-chunks whose
    // LevelDB index byte runs from -4 to 19. Internal y stays 0-based from
    // the bottom of the world, so internal y = world y + 64 there.
    private final int mSubChunkOffset;
    private final int mSubChunkCount;
    private final int mHeightLimit;
    private boolean mIs3D;

    BedrockChunk(WorldData worldData, Version version, int chunkX, int chunkZ, Dimension dimension,
                 boolean createIfMissing) {
        super(worldData, version, chunkX, chunkZ, dimension);
        boolean extended = version.id >= Version.V1_18_PLUS.id && dimension == Dimension.OVERWORLD;
        mSubChunkOffset = extended ? -4 : 0;
        mSubChunkCount = extended ? 24 : 16;
        mHeightLimit = extended ? 384 : 256;
        mVoidList = new boolean[mSubChunkCount];
        mErrorList = new boolean[mSubChunkCount];
        mDirtyList = new boolean[mSubChunkCount];
        mTerrainSubChunks = new TerrainSubChunk[mSubChunkCount];
        load2dData(createIfMissing);
        mHasBlockLight = true;
        mIs2dDirty = false;
    }

    private void load2dData(boolean createIfMissing) {
        if (data2D == null) {
            try {
                byte[] rawData = mWorldData.get().getChunkData(
                        mChunkX, mChunkZ, ChunkTag.DATA_2D, mDimension, (byte) 0, false);
                if (rawData == null) {
                    // Since MCPE 1.18 a chunk may only carry Data3D (heightmap + 3D biomes).
                    byte[] raw3D = mWorldData.get().getChunkData(
                            mChunkX, mChunkZ, ChunkTag.DATA_3D, mDimension, (byte) 0, false);
                    if (raw3D != null) {
                        this.data2D = synthesizeData2D(raw3D);
                        mIs3D = true;
                        return;
                    }
                }
                if (rawData == null) {
                    if (createIfMissing) {
                        this.data2D = ByteBuffer.allocate(DATA2D_LENGTH);
                    } else {
                        mIsError = true;
                        mIsVoid = true;
                    }
                    return;
                }
                this.data2D = ByteBuffer.wrap(rawData);
            } catch (Exception e) {
                if (BuildConfig.DEBUG) {
                    Log.d(this, e);
                }
                mIsError = true;
                mIsVoid = true;
            }
        }
    }

    /**
     * Builds the legacy 2D buffer (heightmap + one biome byte per column) from
     * a Data3D record. Data3D layout: 256 little-endian int16 heightmap values
     * (relative to the bottom of the world, matching the internal y
     * coordinates), followed by one paletted biome storage per sub-chunk.
     * The surface biome of a column is taken from the sub-chunk that contains
     * its highest block.
     */
    private ByteBuffer synthesizeData2D(byte[] raw3D) {
        ByteBuffer out = ByteBuffer.allocate(DATA2D_LENGTH);
        int heightBytes = Math.min(POS_BIOME_DATA, raw3D.length);
        out.put(raw3D, 0, heightBytes);
        try {
            ByteBuffer raw = ByteBuffer.wrap(raw3D);
            raw.order(ByteOrder.LITTLE_ENDIAN);
            raw.position(POS_BIOME_DATA);
            BiomeStorage[] storages = new BiomeStorage[mSubChunkCount];
            for (int i = 0; i < mSubChunkCount; i++) {
                if (raw.remaining() <= 0) break;
                storages[i] = new BiomeStorage(raw);
            }
            for (int z = 0; z < 16; z++) {
                for (int x = 0; x < 16; x++) {
                    short h = out.getShort(POS_HEIGHTMAP + (get2dOffset(x, z) << 1));
                    int surfaceY = (((h & 0xff) << 8) | ((h >> 8) & 0xff)) - 1;
                    int biome = 1; // plains fallback
                    if (surfaceY >= 0) {
                        int which = Math.min(surfaceY >> 4, mSubChunkCount - 1);
                        BiomeStorage storage = storages[which];
                        if (storage != null) biome = storage.getBiome(x, surfaceY & 0xf, z);
                    }
                    out.put(POS_BIOME_DATA + get2dOffset(x, z), (byte) biome);
                }
            }
        } catch (Exception e) {
            if (BuildConfig.DEBUG) {
                Log.d(this, e);
            }
            // Fill biomes with plains so grass colouring still works.
            for (int i = POS_BIOME_DATA; i < DATA2D_LENGTH; i++) out.put(i, (byte) 1);
        }
        out.position(0);
        return out;
    }

    /** One paletted biome storage of a Data3D record (same packing as block storages). */
    private static final class BiomeStorage {
        private final int bits;
        private final int[] words;
        private final int[] palette;

        BiomeStorage(ByteBuffer raw) {
            bits = (raw.get() & 0xff) >> 1;
            if (bits == 0) {
                words = null;
                int first = raw.getInt();
                if (first < 1 || first > 512) {
                    // The int was the single palette entry itself.
                    palette = new int[]{first};
                } else {
                    palette = new int[first];
                    for (int i = 0; i < first; i++) palette[i] = raw.getInt();
                }
                return;
            }
            int wordCount = (4095 / (32 / bits) + 1);
            words = new int[wordCount];
            for (int i = 0; i < wordCount; i++) words[i] = raw.getInt();
            int psize = raw.getInt();
            palette = new int[psize];
            for (int i = 0; i < psize; i++) palette[i] = raw.getInt();
        }

        int getBiome(int x, int y, int z) {
            if (bits == 0) return palette[0];
            int offset = (((x << 4) | z) << 4) | y;
            int perWord = 32 / bits;
            int word = words[offset / perWord];
            int idx = (word >> ((offset % perWord) * bits)) & ((1 << bits) - 1);
            return idx < palette.length ? palette[idx] : 0;
        }
    }

    @Nullable
    private TerrainSubChunk getSubChunk(int which, boolean createIfMissing) {
        if (mIsError || mVoidList[which]) return null;
        TerrainSubChunk ret = mTerrainSubChunks[which];
        if (ret == null) {
            byte[] raw;
            WorldData worldData = mWorldData.get();
            try {
                raw = worldData.getChunkData(mChunkX, mChunkZ,
                        ChunkTag.TERRAIN, mDimension, (byte) (which + mSubChunkOffset), true);
                if (raw == null && !createIfMissing) {
                    mVoidList[which] = true;
                    return null;
                }
            } catch (Exception e) {
                if (BuildConfig.DEBUG) {
                    Log.d(this, e);
                }
                mErrorList[which] = true;
                mVoidList[which] = true;
                return null;
            }
            ret = raw == null ?
                    TerrainSubChunk.createEmpty(8) :
                    TerrainSubChunk.create(raw);
            if (ret == null || ret.isError()) {
                mVoidList[which] = true;
                mErrorList[which] = true;
                ret = null;
            } else if (!ret.hasBlockLight()) mHasBlockLight = false;
            mTerrainSubChunks[which] = ret;
        }
        return ret;
    }

    private int get2dOffset(int x, int z) {
        return (z << 4) | x;
    }

    @Override
    public boolean supportsBlockLightValues() {
        return mHasBlockLight;
    }

    @Override
    public boolean supportsHeightMap() {
        return true;
    }

    @Override
    public int getHeightLimit() {
        return mHeightLimit;
    }

    @Override
    public int getHeightMapValue(int x, int z) {
        if (mIsVoid) return 0;
        short h = data2D.getShort(POS_HEIGHTMAP + (get2dOffset(x, z) << 1));
        return ((h & 0xff) << 8) | ((h >> 8) & 0xff);
    }

    private void setHeightMapValue(int x, int z, short height) {
        if (mIsVoid) return;
        data2D.putShort(POS_HEIGHTMAP + (get2dOffset(x, z) << 1), Short.reverseBytes(height));
    }

    @Override
    public int getBiome(int x, int z) {
        if (mIsVoid) return 0;
        return data2D.get(POS_BIOME_DATA + get2dOffset(x, z));
    }

    @Override
    public void setBiome(int x, int z, int id) {
        if (mIsVoid) return;
        data2D.put(POS_BIOME_DATA + get2dOffset(x, z), (byte) id);
        mIs2dDirty = true;
    }

    private int getNoise(int x, int z) {
        // noise values are between -1 and 1
        // 0.0001 is added to the coordinates because integer values result in 0
        double xval = (mChunkX << 4) | x;
        double zval = (mChunkZ << 4) | z;
        double oct1 = Noise.noise(
                (xval / 100.0) % 256 + 0.0001,
                (zval / 100.0) % 256 + 0.0001);
        double oct2 = Noise.noise(
                (xval / 20.0) % 256 + 0.0001,
                (zval / 20.0) % 256 + 0.0001);
        double oct3 = Noise.noise(
                (xval / 3.0) % 256 + 0.0001,
                (zval / 3.0) % 256 + 0.0001);
        return (int) (60 + (40 * oct1) + (14 * oct2) + (6 * oct3));
    }

    @Override
    public int getGrassColor(int x, int z) {
        Biome biome = Biome.getBiome(getBiome(x, z) & 0xff);
        int noise = getNoise(x, z);
        int r = 30 + (biome.color.red / 5) + noise;
        int g = 110 + (biome.color.green / 5) + noise;
        int b = 30 + (biome.color.blue / 5) + noise;
        return ColorUtil.truncateRgb(r, g, b);
    }

    @NonNull
    @Override
    public BlockTemplate getBlockTemplate(int x, int y, int z, int layer) {
        if (x >= 16 || y >= mHeightLimit || z >= 16 || x < 0 || y < 0 || z < 0 || mIsVoid)
            return BlockTemplates.getAirTemplate();
        TerrainSubChunk subChunk = getSubChunk(y >> 4, false);
        if (subChunk == null)
            return BlockTemplates.getAirTemplate();
        return subChunk.getBlockTemplate(x, y & 0xf, z, layer);
    }

    @NonNull
    @Override
    public Block getBlock(int x, int y, int z, int layer) {
        if (x >= 16 || y >= mHeightLimit || z >= 16 || x < 0 || y < 0 || z < 0 || mIsVoid)
            throw new IllegalArgumentException();
        TerrainSubChunk subChunk = getSubChunk(y >> 4, false);
        if (subChunk == null)
            return BlockTemplates.getAirTemplate().getBlock();
        return subChunk.getBlock(x, y & 0xf, z, layer);
    }

    @Override
    public void setBlock(int x, int y, int z, int layer, @NonNull Block block) {
        if (x >= 16 || y >= mHeightLimit || z >= 16 || x < 0 || y < 0 || z < 0 || mIsVoid)
            return;
        int which = y >> 4;
        TerrainSubChunk subChunk = getSubChunk(which, true);
        if (subChunk == null) return;
        subChunk.setBlock(x, y & 0xf, z, layer, block);
        mDirtyList[which] = true;
        BlockTemplate template = BlockTemplates.getBest(block);
        // Height increased.
        if (template != BlockTemplates.getAirTemplate() && getHeightMapValue(x, z) < y) {
            mIs2dDirty = true;
            setHeightMapValue(x, z, (short) (y + 1));
            // Roof removed.
        } else if (template == BlockTemplates.getAirTemplate() && getHeightMapValue(x, z) == y) {
            mIs2dDirty = true;
            int height = 0;
            for (int h = y - 1; h >= 0; h--) {
                if (getBlockTemplate(x, h, z) != BlockTemplates.getAirTemplate()) {
                    height = h + 1;
                    break;
                }
            }
            setHeightMapValue(x, z, (short) height);
        }
    }

    @Override
    public int getBlockLightValue(int x, int y, int z) {
        if (!mHasBlockLight || x >= 16 || y >= mHeightLimit || z >= 16 || x < 0 || y < 0 || z < 0 || mIsVoid)
            return 0;
        TerrainSubChunk subChunk = getSubChunk(y >> 4, false);
        if (subChunk == null) return 0;
        return subChunk.getBlockLightValue(x, y & 0xf, z);
    }

    @Override
    public int getSkyLightValue(int x, int y, int z) {
        if (x >= 16 || y >= mHeightLimit || z >= 16 || x < 0 || y < 0 || z < 0 || mIsVoid)
            return 0;
        TerrainSubChunk subChunk = getSubChunk(y >> 4, false);
        if (subChunk == null) return 0;
        return subChunk.getSkyLightValue(x, y & 0xf, z);
    }

    @Override
    public int getHighestBlockYUnderAt(int x, int z, int y) {
        if (x >= 16 || y >= mHeightLimit || z >= 16 || x < 0 || y < 0 || z < 0 || mIsVoid)
            return -1;
        TerrainSubChunk subChunk;
        for (int which = y >> 4; which >= 0; which--) {
            subChunk = getSubChunk(which, false);
            if (subChunk == null) continue;
            for (int innerY = (which == (y >> 4)) ? y & 0xf : 15; innerY >= 0; innerY--) {
                if (subChunk.getBlockTemplate(x, innerY, z, 0) != BlockTemplates.getAirTemplate())
                    return (which << 4) | innerY;
            }
        }
        return -1;
    }

    @Override
    public int getCaveYUnderAt(int x, int z, int y) {
        if (x >= 16 || y >= mHeightLimit || z >= 16 || x < 0 || y < 0 || z < 0 || mIsVoid)
            return -1;
        TerrainSubChunk subChunk;
        for (int which = y >> 4; which >= 0; which--) {
            subChunk = getSubChunk(which, false);
            if (subChunk == null) continue;
            for (int innerY = (which == (y >> 4)) ? y & 0xf : 15; innerY >= 0; innerY--) {
                if (subChunk.getBlockTemplate(x, innerY, z, 0) == BlockTemplates.getAirTemplate())
                    return (which << 4) | innerY;
            }
        }
        return -1;
    }

    @Override
    public void save() throws WorldData.WorldDBException, IOException {

        if (mIsError || mIsVoid) return;

        WorldData worldData = mWorldData.get();
        if (worldData == null)
            throw new RuntimeException("World data is null.");

        // Save biome and hightmap. Data3D chunks keep their 2D data inside the
        // Data3D record, so the synthesized buffer must not be written back
        // as a legacy Data2D record.
        if (mIs2dDirty && !mIs3D)
            worldData.writeChunkData(
                    mChunkX, mChunkZ, ChunkTag.DATA_2D, mDimension, (byte) 0, false, data2D.array());

        // Save subChunks.
        for (int i = 0, mTerrainSubChunksLength = mTerrainSubChunks.length; i < mTerrainSubChunksLength; i++) {
            TerrainSubChunk subChunk = mTerrainSubChunks[i];
            if (subChunk == null || mVoidList[i] || !mDirtyList[i]) continue;
            //Log.d(this,"Saving "+i);
            subChunk.save(worldData, mChunkX, mChunkZ, mDimension, i + mSubChunkOffset);
        }
    }
}
