package com.mithrilmania.blocktopograph.map;

import android.content.Context;

import com.mithrilmania.blocktopograph.R;
import com.mithrilmania.blocktopograph.util.NamedBitmapProvider;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * Localized display names and filter categories for marker types.
 * Names follow the app language: Japanese when the app locale is Japanese,
 * the built-in English names otherwise.
 */
public final class MarkerLabels {

    public enum Category {CREATURES, MONSTERS, OBJECTS, BLOCKS}

    private static final Map<Entity, String> JA_ENTITY = new EnumMap<>(Entity.class);
    private static final Map<TileEntity, String> JA_TILE = new EnumMap<>(TileEntity.class);

    private static final Set<Entity> CREATURES = EnumSet.of(
            Entity.CHICKEN, Entity.COW, Entity.PIG, Entity.SHEEP, Entity.WOLF,
            Entity.VILLAGER, Entity.MUSHROOM_COW, Entity.SQUID, Entity.RABBIT,
            Entity.BAT, Entity.VILLAGER_GOLEM, Entity.SNOW_MAN, Entity.OZELOT,
            Entity.HORSE, Entity.HORSE_DONKEY, Entity.HORSE_MULE,
            Entity.HORSE_SKELETON, Entity.HORSE_ZOMBIE, Entity.LLAMA,
            Entity.PARROT, Entity.COD, Entity.SALMON, Entity.TROPICALFISH,
            Entity.PUFFERFISH, Entity.TURTLE, Entity.DOLPHIN,
            Entity.WANDERINGTRADER, Entity.CAT, Entity.PANDA, Entity.NPC,
            Entity.BEE, Entity.TRADER_LLAMA, Entity.PLAYER,
            Entity.POLAR_BEAR, Entity.FOX, Entity.GLOW_SQUID,
            Entity.HAPPY_GHAST, Entity.COPPER_GOLEM, Entity.GOAT,
            Entity.STRIDER, Entity.CAMEL, Entity.SNIFFER, Entity.ARMADILLO,
            Entity.AXOLOTL, Entity.FROG, Entity.TADPOLE, Entity.NAUTILUS,
            Entity.ALLAY);

    private static final Set<Entity> MONSTERS = EnumSet.of(
            Entity.ZOMBIE, Entity.CREEPER, Entity.SKELETON, Entity.SPIDER,
            Entity.PIG_ZOMBIE, Entity.SLIME, Entity.ENDERMAN, Entity.SILVERFISH,
            Entity.CAVE_SPIDER, Entity.GHAST, Entity.LAVA_SLIME, Entity.BLAZE,
            Entity.ZOMBIE_VILLAGER, Entity.WITCH, Entity.SKELETON_STRAY,
            Entity.ZOMBIE_HUSK, Entity.SKELETON_WITHER, Entity.GUARDIAN,
            Entity.ELDER_GAURDIAN, Entity.WITHER_BOSS, Entity.ENDER_DRAGON,
            Entity.SHULKER, Entity.ENDERMITE, Entity.GIANT, Entity.PILLAGER,
            Entity.DROWNED, Entity.PHANTOM, Entity.CAMEL_HUSK,
            Entity.ZOMBIE_NAUTILUS);

    static {
        JA_ENTITY.put(Entity.CHICKEN, "ニワトリ");
        JA_ENTITY.put(Entity.COW, "ウシ");
        JA_ENTITY.put(Entity.PIG, "ブタ");
        JA_ENTITY.put(Entity.SHEEP, "ヒツジ");
        JA_ENTITY.put(Entity.WOLF, "オオカミ");
        JA_ENTITY.put(Entity.VILLAGER, "村人");
        JA_ENTITY.put(Entity.MUSHROOM_COW, "ムーシュルーム");
        JA_ENTITY.put(Entity.SQUID, "イカ");
        JA_ENTITY.put(Entity.RABBIT, "ウサギ");
        JA_ENTITY.put(Entity.BAT, "コウモリ");
        JA_ENTITY.put(Entity.VILLAGER_GOLEM, "アイアンゴーレム");
        JA_ENTITY.put(Entity.SNOW_MAN, "スノウゴーレム");
        JA_ENTITY.put(Entity.OZELOT, "ヤマネコ");
        JA_ENTITY.put(Entity.HORSE, "ウマ");
        JA_ENTITY.put(Entity.HORSE_DONKEY, "ロバ");
        JA_ENTITY.put(Entity.HORSE_MULE, "ラバ");
        JA_ENTITY.put(Entity.HORSE_SKELETON, "スケルトンホース");
        JA_ENTITY.put(Entity.HORSE_ZOMBIE, "ゾンビホース");
        JA_ENTITY.put(Entity.ARMOR_STAND, "防具立て");
        JA_ENTITY.put(Entity.ZOMBIE, "ゾンビ");
        JA_ENTITY.put(Entity.CREEPER, "クリーパー");
        JA_ENTITY.put(Entity.SKELETON, "スケルトン");
        JA_ENTITY.put(Entity.SPIDER, "クモ");
        JA_ENTITY.put(Entity.PIG_ZOMBIE, "ゾンビピッグマン");
        JA_ENTITY.put(Entity.SLIME, "スライム");
        JA_ENTITY.put(Entity.ENDERMAN, "エンダーマン");
        JA_ENTITY.put(Entity.SILVERFISH, "シルバーフィッシュ");
        JA_ENTITY.put(Entity.CAVE_SPIDER, "洞窟グモ");
        JA_ENTITY.put(Entity.GHAST, "ガスト");
        JA_ENTITY.put(Entity.LAVA_SLIME, "マグマキューブ");
        JA_ENTITY.put(Entity.BLAZE, "ブレイズ");
        JA_ENTITY.put(Entity.ZOMBIE_VILLAGER, "ゾンビ村人");
        JA_ENTITY.put(Entity.WITCH, "ウィッチ");
        JA_ENTITY.put(Entity.SKELETON_STRAY, "ストレイ");
        JA_ENTITY.put(Entity.ZOMBIE_HUSK, "ハスク");
        JA_ENTITY.put(Entity.SKELETON_WITHER, "ウィザースケルトン");
        JA_ENTITY.put(Entity.GUARDIAN, "ガーディアン");
        JA_ENTITY.put(Entity.ELDER_GAURDIAN, "エルダーガーディアン");
        JA_ENTITY.put(Entity.NPC, "NPC");
        JA_ENTITY.put(Entity.WITHER_BOSS, "ウィザー");
        JA_ENTITY.put(Entity.ENDER_DRAGON, "エンダードラゴン");
        JA_ENTITY.put(Entity.SHULKER, "シュルカー");
        JA_ENTITY.put(Entity.ENDERMITE, "エンダーマイト");
        JA_ENTITY.put(Entity.LEARN_TO_CODE_MASCOT, "Learn to Code マスコット");
        JA_ENTITY.put(Entity.GIANT, "巨大ゾンビ");
        JA_ENTITY.put(Entity.CAMERA, "カメラ");
        JA_ENTITY.put(Entity.PLAYER, "プレイヤー");
        JA_ENTITY.put(Entity.ITEM, "ドロップアイテム");
        JA_ENTITY.put(Entity.PRIMED_TNT, "着火されたTNT");
        JA_ENTITY.put(Entity.FALLING_SAND, "落下中のブロック");
        JA_ENTITY.put(Entity.ITEM_FRAME, "額縁");
        JA_ENTITY.put(Entity.THROWN_EXP_BOTTLE, "エンチャントの瓶");
        JA_ENTITY.put(Entity.XP_ORB, "経験値オーブ");
        JA_ENTITY.put(Entity.EYE_OF_ENDER_SIGNAL, "エンダーアイ");
        JA_ENTITY.put(Entity.ENDER_CRYSTAL, "エンドクリスタル");
        JA_ENTITY.put(Entity.SHULKER_BULLET, "シュルカーの弾");
        JA_ENTITY.put(Entity.FISHING_HOOK, "釣り針");
        JA_ENTITY.put(Entity.CHALKBOARD, "黒板");
        JA_ENTITY.put(Entity.DRAGON_FIREBALL, "ドラゴンの火球");
        JA_ENTITY.put(Entity.ARROW, "矢");
        JA_ENTITY.put(Entity.SNOWBALL, "雪玉");
        JA_ENTITY.put(Entity.THROWN_EGG, "投げた卵");
        JA_ENTITY.put(Entity.PAINTING, "絵画");
        JA_ENTITY.put(Entity.MINECART_RIDEABLE, "トロッコ");
        JA_ENTITY.put(Entity.LARGE_FIREBALL, "ガストの火球");
        JA_ENTITY.put(Entity.THROWN_POTION, "スプラッシュポーション");
        JA_ENTITY.put(Entity.THROWN_ENDERPEARL, "投げたエンダーパール");
        JA_ENTITY.put(Entity.LEASH_KNOT, "リードの結び目");
        JA_ENTITY.put(Entity.WITHER_SKULL, "ウィザーの頭蓋骨");
        JA_ENTITY.put(Entity.BOAT, "ボート");
        JA_ENTITY.put(Entity.LIGHTNING, "雷");
        JA_ENTITY.put(Entity.SMALL_FIREBALL, "ブレイズの火球");
        JA_ENTITY.put(Entity.AREA_EFFECT_CLOUD, "エリアエフェクトクラウド");
        JA_ENTITY.put(Entity.MINECART_HOPPER, "ホッパー付きトロッコ");
        JA_ENTITY.put(Entity.MINECART_TNT, "TNT付きトロッコ");
        JA_ENTITY.put(Entity.MINECART_CHEST, "チェスト付きトロッコ");
        JA_ENTITY.put(Entity.LINGERING_POTION, "残留ポーション");
        JA_ENTITY.put(Entity.MINECART_SPAWNER, "スポナー付きトロッコ");
        JA_ENTITY.put(Entity.MINECART_COMMAND_BLOCK, "コマンドブロック付きトロッコ");
        JA_ENTITY.put(Entity.MINECART_FURNACE, "かまど付きトロッコ");
        JA_ENTITY.put(Entity.FIREWORKS_ROCKET_ENTITY, "花火ロケット");
        JA_ENTITY.put(Entity.PILLAGER, "ピリジャー");
        JA_ENTITY.put(Entity.DROWNED, "ドラウンド");
        JA_ENTITY.put(Entity.PUFFERFISH, "フグ");
        JA_ENTITY.put(Entity.LLAMA, "ラマ");
        JA_ENTITY.put(Entity.TROPICALFISH, "熱帯魚");
        JA_ENTITY.put(Entity.PARROT, "オウム");
        JA_ENTITY.put(Entity.COD, "タラ");
        JA_ENTITY.put(Entity.SALMON, "サケ");
        JA_ENTITY.put(Entity.TURTLE, "カメ");
        JA_ENTITY.put(Entity.DOLPHIN, "イルカ");
        JA_ENTITY.put(Entity.WANDERINGTRADER, "行商人");
        JA_ENTITY.put(Entity.PHANTOM, "ファントム");
        JA_ENTITY.put(Entity.THROWNTRIDENT, "トライデント");
        JA_ENTITY.put(Entity.UNKNOWN, "不明");
        JA_ENTITY.put(Entity.CAT, "ネコ");
        JA_ENTITY.put(Entity.PANDA, "パンダ");
        JA_ENTITY.put(Entity.BEE, "ミツバチ");
        JA_ENTITY.put(Entity.TRADER_LLAMA, "行商人のラマ");
        JA_ENTITY.put(Entity.CUSHION, "クッション");
        JA_ENTITY.put(Entity.POLAR_BEAR, "シロクマ");
        JA_ENTITY.put(Entity.FOX, "キツネ");
        JA_ENTITY.put(Entity.GLOW_SQUID, "ヒカリイカ");
        JA_ENTITY.put(Entity.HAPPY_GHAST, "ハッピーガスト");
        JA_ENTITY.put(Entity.COPPER_GOLEM, "カッパーゴーレム");
        JA_ENTITY.put(Entity.GOAT, "ヤギ");
        JA_ENTITY.put(Entity.STRIDER, "ストライダー");
        JA_ENTITY.put(Entity.CAMEL, "ラクダ");
        JA_ENTITY.put(Entity.CAMEL_HUSK, "ラクダハスク");
        JA_ENTITY.put(Entity.SNIFFER, "スニッファー");
        JA_ENTITY.put(Entity.ARMADILLO, "アルマジロ");
        JA_ENTITY.put(Entity.AXOLOTL, "ウーパールーパー");
        JA_ENTITY.put(Entity.FROG, "カエル");
        JA_ENTITY.put(Entity.TADPOLE, "オタマジャクシ");
        JA_ENTITY.put(Entity.NAUTILUS, "オウムガイ");
        JA_ENTITY.put(Entity.ZOMBIE_NAUTILUS, "ゾンビオウムガイ");
        JA_ENTITY.put(Entity.ALLAY, "アレイ");

        JA_TILE.put(TileEntity.CHEST, "チェスト");
        JA_TILE.put(TileEntity.TRAPPED_CHEST, "トラップチェスト");
        JA_TILE.put(TileEntity.ENDER_CHEST, "エンダーチェスト");
        JA_TILE.put(TileEntity.MOB_SPAWNER, "モブスポナー");
        JA_TILE.put(TileEntity.END_PORTAL, "エンドポータル");
        JA_TILE.put(TileEntity.BEACON, "ビーコン");
    }

    private MarkerLabels() {
    }

    public static boolean isJapanese(Context context) {
        return "ja".equals(context.getResources().getConfiguration()
                .getLocales().get(0).getLanguage());
    }

    public static String displayName(Context context, NamedBitmapProvider provider) {
        if (provider != null && isJapanese(context)) {
            String ja = null;
            if (provider instanceof Entity) ja = JA_ENTITY.get(provider);
            else if (provider instanceof TileEntity) ja = JA_TILE.get(provider);
            if (ja != null) return ja;
        }
        return provider == null ? "" : provider.getBitmapDisplayName();
    }

    public static Category categoryOf(NamedBitmapProvider provider) {
        if (provider instanceof TileEntity) return Category.BLOCKS;
        if (provider instanceof Entity) {
            if (CREATURES.contains(provider)) return Category.CREATURES;
            if (MONSTERS.contains(provider)) return Category.MONSTERS;
        }
        return Category.OBJECTS;
    }

    public static int categoryTitleRes(Category category) {
        switch (category) {
            case CREATURES:
                return R.string.marker_cat_creatures;
            case MONSTERS:
                return R.string.marker_cat_monsters;
            case BLOCKS:
                return R.string.marker_cat_blocks;
            default:
                return R.string.marker_cat_objects;
        }
    }
}
