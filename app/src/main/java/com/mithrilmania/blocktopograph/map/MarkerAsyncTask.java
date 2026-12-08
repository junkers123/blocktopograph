package com.mithrilmania.blocktopograph.map;

import android.os.AsyncTask;
import android.view.ViewGroup;
import android.view.ViewParent;

import com.litl.leveldb.Iterator;
import com.mithrilmania.blocktopograph.Log;
import com.mithrilmania.blocktopograph.WorldActivityInterface;
import com.mithrilmania.blocktopograph.WorldData;
import com.mithrilmania.blocktopograph.chunk.Chunk;
import com.mithrilmania.blocktopograph.chunk.NBTChunkData;
import com.mithrilmania.blocktopograph.nbt.convert.DataConverter;
import com.mithrilmania.blocktopograph.map.marker.AbstractMarker;
import com.mithrilmania.blocktopograph.nbt.tags.CompoundTag;
import com.mithrilmania.blocktopograph.nbt.tags.FloatTag;
import com.mithrilmania.blocktopograph.nbt.tags.IntTag;
import com.mithrilmania.blocktopograph.nbt.tags.ListTag;
import com.mithrilmania.blocktopograph.nbt.tags.StringTag;
import com.mithrilmania.blocktopograph.nbt.tags.Tag;

import java.lang.ref.WeakReference;
import java.util.Collection;
import java.util.List;

/**
 * Load the NBT of the chunks and output the markers, async with both map-rendering and UI
 */
public class MarkerAsyncTask extends AsyncTask<Void, AbstractMarker, Void> {

    private final WeakReference<WorldActivityInterface> worldProvider;

    private final int minChunkX, minChunkZ, maxChunkX, maxChunkZ;
    private final Dimension dimension;


    public MarkerAsyncTask(WorldActivityInterface worldProvider, int minChunkX, int minChunkZ,
                           int maxChunkX, int maxChunkZ, Dimension dimension) {
        this.minChunkX = minChunkX;
        this.minChunkZ = minChunkZ;
        this.maxChunkX = maxChunkX;
        this.maxChunkZ = maxChunkZ;
        this.dimension = dimension;

        this.worldProvider = new WeakReference<>(worldProvider);
    }

    @Override
    protected Void doInBackground(Void... v) {

        int cX, cZ;
        for (cZ = minChunkZ; cZ < maxChunkZ; cZ++) {
            for (cX = minChunkX; cX < maxChunkX; cX++) {
                loadEntityMarkers(cX, cZ);
                loadTileEntityMarkers(cX, cZ);
                loadCustomMarkers(cX, cZ);
            }
        }
        loadActorMarkers();

        return null;
    }

    /**
     * Current Bedrock worlds store entities as standalone "actorprefix" records
     * instead of per-chunk entity data (chunk tag 0x32), so scan those records
     * once per task and publish the ones inside this task's bounds.
     */
    private void loadActorMarkers() {
        try {
            WorldActivityInterface wai = worldProvider.get();
            if (wai == null) return;
            WorldData worldData = wai.getWorld().getWorldData();
            if (worldData == null || worldData.db == null) return;

            byte[] prefix = "actorprefix".getBytes("UTF-8");
            Iterator it = worldData.db.iterator();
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
                    CompoundTag c = (CompoundTag) tag;

                    Tag dimTag = c.getChildTagByKey("DimensionId");
                    if (dimTag instanceof IntTag && ((IntTag) dimTag).getValue() != null
                            && ((IntTag) dimTag).getValue() != dimension.id) continue;

                    Tag idenTag = c.getChildTagByKey("identifier");
                    if (!(idenTag instanceof StringTag)) continue;
                    String identifier = ((StringTag) idenTag).getValue();
                    if (identifier == null) continue;

                    Tag posTag = c.getChildTagByKey("Pos");
                    if (!(posTag instanceof ListTag)) continue;
                    List<Tag> pos = ((ListTag) posTag).getValue();
                    if (pos == null || pos.size() < 3) continue;
                    float xf = ((FloatTag) pos.get(0)).getValue();
                    float yf = ((FloatTag) pos.get(1)).getValue();
                    float zf = ((FloatTag) pos.get(2)).getValue();

                    if (xf < minChunkX * 16 || xf >= maxChunkX * 16
                            || zf < minChunkZ * 16 || zf >= maxChunkZ * 16) continue;

                    Entity e = Entity.getEntity(identifier);
                    if (e == null) e = Entity.UNKNOWN;
                    //Dropped items are not rendered as markers: Entity.ITEM
                    //has no sprite (sheetPos -1), so every dropped item used
                    //to show up as an "?" marker.
                    if (e == Entity.ITEM) continue;
                    publishProgress(new AbstractMarker(Math.round(xf), Math.round(yf),
                            Math.round(zf), dimension, e, false));
                }
            }
            it.close();
        } catch (Exception e) {
            Log.d(this, e);
        }
    }

    private void loadEntityMarkers(int chunkX, int chunkZ) {
        try {
            Chunk chunk = worldProvider.get().getWorld().getWorldData()
                    .getChunk(chunkX, chunkZ, dimension);

            NBTChunkData entityData = chunk.getEntity();

            if (entityData == null) return;

            entityData.load();

            if (entityData.tags == null) return;

            for (Tag tag : entityData.tags) {
                if (!(tag instanceof CompoundTag)) continue;
                CompoundTag compoundTag = (CompoundTag) tag;
                Entity e = null;
                {
                    Tag idTag = compoundTag.getChildTagByKey("id");
                    if (idTag instanceof IntTag) {
                        Integer id = ((IntTag) idTag).getValue();
                        if (id != null) e = Entity.getEntity(id);
                    }
                }
                if (e == null) {
                    Tag idenTag = compoundTag.getChildTagByKey("identifier");
                    if (idenTag instanceof StringTag) {
                        String identifier = ((StringTag) idenTag).getValue();
                        if (identifier != null) e = Entity.getEntity(identifier);
                    }
                }
                if (e == null) e = Entity.UNKNOWN;
                //Same dropped-item exclusion as loadActorMarkers.
                if (e == Entity.ITEM) continue;
                List<Tag> pos = ((ListTag) compoundTag.getChildTagByKey("Pos")).getValue();
                float xf = ((FloatTag) pos.get(0)).getValue();
                float yf = ((FloatTag) pos.get(1)).getValue();
                float zf = ((FloatTag) pos.get(2)).getValue();

                this.publishProgress(new AbstractMarker(Math.round(xf), Math.round(yf), Math.round(zf), dimension, e, false));
            }

        } catch (Exception e) {
            Log.d(this, e);
        }
    }

    private void loadTileEntityMarkers(int chunkX, int chunkZ) {
        try {
            Chunk chunk = worldProvider.get().getWorld().getWorldData()
                    .getChunk(chunkX, chunkZ, dimension);

            NBTChunkData tileEntityData = chunk.getBlockEntity();

            if (tileEntityData == null) return;

            tileEntityData.load();

            if (tileEntityData.tags == null) return;

            for (Tag tag : tileEntityData.tags) {
                if (tag instanceof CompoundTag) {
                    CompoundTag compoundTag = (CompoundTag) tag;
                    String name = ((StringTag) compoundTag.getChildTagByKey("id")).getValue();
                    TileEntity te = TileEntity.getTileEntity(name);
                    if (te != null && te.getBitmap() != null) {
                        int eX = ((IntTag) compoundTag.getChildTagByKey("x")).getValue();
                        int eY = ((IntTag) compoundTag.getChildTagByKey("y")).getValue();
                        int eZ = ((IntTag) compoundTag.getChildTagByKey("z")).getValue();

                        this.publishProgress(new AbstractMarker(Math.round(eX), Math.round(eY), Math.round(eZ), dimension, te, false));
                    }
                }
            }

        } catch (Exception e) {
            Log.d(this, e);
        }
    }

    private void loadCustomMarkers(int chunkX, int chunkZ) {
        WorldActivityInterface wai = worldProvider.get();
        Collection<AbstractMarker> chunk = wai.getWorld().getMarkerManager()
                .getMarkersOfChunk(chunkX, chunkZ);
        AbstractMarker[] markers = new AbstractMarker[chunk.size()];
        this.publishProgress(chunk.toArray(markers));
    }

    @Override
    protected void onProgressUpdate(AbstractMarker... values) {
        WorldActivityInterface wai = worldProvider.get();

        // Some of the marks may have been added to screen already, remove first.
        // TODO: Why not just skipping them?
        for (AbstractMarker marker : values) {
            // 2019/2/27 fixing crash here.
            // Fatal Exception: java.lang.IllegalStateException
            // The specified child already has a parent.
            // You must call removeView() on the child's parent first.
            // com.qozix.tileview.markers.MarkerLayout.addMarker
            // We found it caused by custom markers reusing issue.
            // Entity and TileEntity marks are all newly created.
            // So we're removing custom marks from parent if present.

            if (marker.view != null) {
                ViewParent par = marker.view.getParent();
                if (par instanceof ViewGroup)
                    ((ViewGroup) par).removeView(marker.view);
            }

            wai.addMarker(marker);
        }
    }


}
