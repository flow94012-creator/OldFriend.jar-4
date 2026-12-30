package com.oldfriend.dream;

import com.oldfriend.OldFriendMod;
import com.oldfriend.entity.FriendEntity;
import com.oldfriend.net.EffectPacket;
import com.oldfriend.net.ModNetwork;
import com.oldfriend.registry.ModEntities;
import com.oldfriend.registry.ModItems;
import com.oldfriend.registry.ModSounds;
import net.minecraft.sounds.SoundSource;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.phys.Vec3;

import java.util.*;

/**
 * Story stages (stored in the player's persistent data, key "stage"):
 *  0 = nothing yet; the first long sleep (from day FIRST_EVENT_DAY) triggers the friend's visit
 *  1 = next sleep leads to dream 1 (the mine)
 *  2 = next sleep leads to dream 2 (the corridor)
 *  3 = finished
 */
public final class DreamManager {
    public static final int FIRST_EVENT_DAY = 2;   // 0-based: 2 = the third night

    public static final ResourceKey<Level> MINE = dimKey("dream_mine");
    public static final ResourceKey<Level> CORRIDOR = dimKey("dream_corridor");

    private static final Set<UUID> BUSY = new HashSet<>();
    private static final Set<UUID> LOCK = new HashSet<>();
    private static final Map<UUID, Corridor> CORRIDORS = new HashMap<>();
    private static final Random RNG = new Random();
    private static BlockPos minePortal = BlockPos.ZERO;

    /** Friend speeds in blocks per second. Player: walking 4.32, sprinting 5.61. */
    public static final double MINE_FRIEND_BPS = 5.0;       // between walking and sprinting: must sprint, mistakes are fatal
    public static final double CORRIDOR_FRIEND_BPS = 4.2;   // player cannot sprint here: slightly slower than walking

    private static final class Corridor { int phase = 0; FriendEntity friend; }

    private static ResourceKey<Level> dimKey(String n) {
        return ResourceKey.create(Registries.DIMENSION, new ResourceLocation(OldFriendMod.MODID, n));
    }

    public static boolean inDream(Level l) { return l.dimension() == MINE || l.dimension() == CORRIDOR; }

    public static CompoundTag data(ServerPlayer p) {
        CompoundTag root = p.getPersistentData();
        if (!root.contains("PlayerPersisted", Tag.TAG_COMPOUND)) root.put("PlayerPersisted", new CompoundTag());
        return root.getCompound("PlayerPersisted");
    }

    public static void reset(UUID id) { BUSY.remove(id); LOCK.remove(id); CORRIDORS.remove(id); }

    public static boolean sleepBlocked(ServerPlayer p) {
        if (BUSY.contains(p.getUUID())) return true;
        CompoundTag d = data(p);
        if (d.contains("noSleepDay")) return p.level().getDayTime() / 24000L <= d.getLong("noSleepDay");
        return false;
    }

    // ---------- helpers ----------
    private static void later(ServerPlayer p, int ticks, Runnable r) {
        Scheduler.later(ticks, () -> { if (!p.hasDisconnected() && !p.isRemoved()) r.run(); });
    }
    private static void laterC(ServerPlayer p, Corridor c, int ticks, Runnable r) {
        later(p, ticks, () -> { if (CORRIDORS.get(p.getUUID()) == c) r.run(); });
    }
    private static void snd(ServerPlayer p, String name, float vol) { ModNetwork.send(p, EffectPacket.sound(name, vol)); }
    private static void glitch(ServerPlayer p, int t) { ModNetwork.send(p, EffectPacket.glitch(t)); }
    private static void fade(ServerPlayer p, int t) { ModNetwork.send(p, EffectPacket.fade(t)); }

    /** One chat message: English line, and the Russian translation right under it. */
    public static void friendSay(ServerPlayer p, String en, String ru) {
        MutableComponent c = Component.literal("<Old Friend> ").withStyle(ChatFormatting.DARK_RED)
                .append(Component.literal(en).withStyle(ChatFormatting.RED))
                .append(Component.literal("\n" + ru).withStyle(ChatFormatting.GRAY, ChatFormatting.ITALIC));
        p.sendSystemMessage(c);
    }

    private static void freeze(ServerPlayer p, int ticks) {
        p.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, ticks, 10, false, false, false));
        p.addEffect(new MobEffectInstance(MobEffects.JUMP, ticks, 128, false, false, false));
    }
    private static void unfreeze(ServerPlayer p) {
        p.removeEffect(MobEffects.MOVEMENT_SLOWDOWN);
        p.removeEffect(MobEffects.JUMP);
    }

    private static FriendEntity spawnFriend(ServerLevel l, double x, double y, double z, FriendEntity.Mode m, double speed) {
        FriendEntity f = ModEntities.FRIEND.get().create(l);
        f.moveTo(x, y, z, 0, 0);
        f.setChaseSpeed(speed);
        f.setMode(m);
        l.addFreshEntity(f);
        return f;
    }

    private static void forceLoad(ServerLevel l) {
        for (int x = -1; x <= 8; x++) for (int z = -1; z <= 8; z++) l.setChunkForced(x, z, true);
    }

    private static void clearFriends(MinecraftServer s) {
        for (ResourceKey<Level> k : List.of(MINE, CORRIDOR, Level.OVERWORLD)) {
            ServerLevel l = s.getLevel(k);
            if (l == null) continue;
            List<Entity> list = new ArrayList<>();
            for (Entity e : l.getAllEntities()) if (e instanceof FriendEntity) list.add(e);
            for (Entity e : list) e.discard();
        }
    }

    // ---------- called when the player has been asleep for a while ----------
    public static void onSleepLong(ServerPlayer p) {
        if (p.level().dimension() != Level.OVERWORLD) return;
        int stage = data(p).getInt("stage");
        long day = p.level().getDayTime() / 24000L;
        if (stage == 0) { if (day >= FIRST_EVENT_DAY) startVisit(p); }
        else if (stage == 1 || stage == 2) enterDream(p, stage);
    }

    // ---------- scene 1: the friend appears next to the bed ----------
    public static void startVisit(ServerPlayer p) {
        UUID id = p.getUUID();
        BUSY.add(id);
        glitch(p, 90); snd(p, "glitch", 1f); snd(p, "static", 0.7f);
        FriendEntity[] holder = new FriendEntity[1];
        later(p, 35, () -> p.stopSleepInBed(true, true));
        later(p, 55, () -> snd(p, "friend_appear", 1f));
        later(p, 80, () -> holder[0] = spawnBeside((ServerLevel) p.level(), p));
        later(p, 100, () -> friendSay(p, "Did you forget about me?", "Ты забыл про меня?"));
        later(p, 170, () -> friendSay(p, "How we used to play together...", "Как мы с тобой играли..."));
        later(p, 250, () -> { glitch(p, 25); snd(p, "friend_vanish", 1f); });
        later(p, 265, () -> { if (holder[0] != null) holder[0].discard(); });
        later(p, 275, () -> { data(p).putInt("stage", 1); BUSY.remove(id); });
    }

    private static FriendEntity spawnBeside(ServerLevel l, ServerPlayer p) {
        FriendEntity f = ModEntities.FRIEND.get().create(l);
        Vec3 look = p.getLookAngle();
        Vec3 dir = new Vec3(look.x, 0, look.z);
        dir = dir.lengthSqr() < 1e-4 ? new Vec3(1, 0, 0) : dir.normalize();
        for (double dist : new double[]{3.0, 2.5, 2.0, 1.5}) {
            f.moveTo(p.getX() + dir.x * dist, p.getY(), p.getZ() + dir.z * dist, 0, 0);
            if (l.noCollision(f)) break;
        }
        f.setMode(FriendEntity.Mode.STATIC);
        l.addFreshEntity(f);
        return f;
    }

    // ---------- entering the dreams ----------
    public static void enterDream(ServerPlayer p, int stage) {
        UUID id = p.getUUID();
        BUSY.add(id);
        CompoundTag d = data(p);
        if (!d.contains("stash")) {
            BlockPos bed = p.getSleepingPos().orElse(p.blockPosition());
            d.putLong("bed", bed.asLong());
            d.putString("bedDim", p.level().dimension().location().toString());
            d.putInt("food", p.getFoodData().getFoodLevel());
        }
        fade(p, 60); snd(p, "static", 0.6f);
        later(p, 25, () -> {
            p.stopSleepInBed(true, true);
            if (!d.contains("stash")) {
                ListTag st = new ListTag();
                p.getInventory().save(st);
                d.put("stash", st);
                p.getInventory().clearContent();
            }
            if (stage == 1) { giveKit(p); startDream1(p, d); }
            else startDream2(p, d);
            BUSY.remove(id);
        });
    }

    private static void giveKit(ServerPlayer p) {
        p.getInventory().add(new ItemStack(Items.IRON_PICKAXE));
        p.getInventory().add(new ItemStack(Items.COOKED_BEEF, 16));
        p.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.IRON_HELMET));
        p.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.IRON_CHESTPLATE));
        p.setItemSlot(EquipmentSlot.LEGS, new ItemStack(Items.IRON_LEGGINGS));
        p.setItemSlot(EquipmentSlot.FEET, new ItemStack(Items.IRON_BOOTS));
    }

    private static void startDream1(ServerPlayer p, CompoundTag d) {
        ServerLevel lvl = p.server.getLevel(MINE);
        if (lvl == null) { OldFriendMod.LOGGER.error("dimension oldfriend:dream_mine missing"); wakeUp(p, false); return; }
        forceLoad(lvl);
        DreamBuilder.Mine m = DreamBuilder.buildMine(lvl, new Random());
        d.putInt("dream", 1);
        p.getFoodData().setFoodLevel(20);
        p.getFoodData().setSaturation(10f);
        p.teleportTo(lvl, m.start().getX() + 0.5, m.start().getY(), m.start().getZ() + 0.5, m.yaw(), 0f);
        spawnFriend(lvl, m.friend().getX() + 0.5, m.friend().getY(), m.friend().getZ() + 0.5, FriendEntity.Mode.IDLE, MINE_FRIEND_BPS);
        minePortal = m.portal();
        snd(p, "ambient_mine", 0.9f);
    }

    private static void startDream2(ServerPlayer p, CompoundTag d) {
        ServerLevel lvl = p.server.getLevel(CORRIDOR);
        if (lvl == null) { OldFriendMod.LOGGER.error("dimension oldfriend:dream_corridor missing"); wakeUp(p, false); return; }
        forceLoad(lvl);
        DreamBuilder.buildCorridor(lvl);
        d.putInt("dream", 2);
        p.getFoodData().setFoodLevel(6);   // food <= 6 => the game does not allow sprinting
        CORRIDORS.put(p.getUUID(), new Corridor());
        p.teleportTo(lvl, 2.5, DreamBuilder.Y0, 3.5, 0f, 0f);
        snd(p, "ambient_mine", 0.7f);
    }

    // ---------- per-tick logic ----------
    public static void tickPlayer(ServerPlayer p) {
        Level lv = p.level();
        if (lv.dimension() == MINE) {
            if (p.tickCount % 420 == 200) snd(p, "ambient_mine", 0.8f);
            // the portal hums: louder when you get closer, so it can be found by ear (not too easy, not too hard)
            if (p.tickCount % 100 == 0 && !minePortal.equals(BlockPos.ZERO))
                ((ServerLevel) lv).playSound(null, minePortal.getX() + 0.5, minePortal.getY() + 1.0, minePortal.getZ() + 0.5,
                        ModSounds.PORTAL_HUM.get(), SoundSource.AMBIENT, 6.0F, 1.0F);
        } else if (lv.dimension() == CORRIDOR) {
            Corridor c = CORRIDORS.get(p.getUUID());
            if (c == null) return;
            if (p.tickCount % 10 == 0 && p.getFoodData().getFoodLevel() != 6) p.getFoodData().setFoodLevel(6);
            if (c.phase == 0 && p.getZ() >= DreamBuilder.TRIGGER_Z) beginTalk(p, c);
        }
    }

    private static void beginTalk(ServerPlayer p, Corridor c) {
        c.phase = 1;
        ServerLevel lvl = (ServerLevel) p.level();
        FriendEntity f = spawnFriend(lvl, 2.5, DreamBuilder.Y0, DreamBuilder.FRIEND_Z, FriendEntity.Mode.STATIC, CORRIDOR_FRIEND_BPS);
        c.friend = f;
        freeze(p, 360);
        glitch(p, 25); snd(p, "friend_appear", 1f);
        laterC(p, c, 40, () -> friendSay(p, "Why did you leave?", "Зачем ты вышел?"));
        laterC(p, c, 100, () -> friendSay(p, "We played together.", "Мы играли вдвоём."));
        laterC(p, c, 130, () -> p.displayClientMessage(Component.literal("Something glimmers in the chest next to you... / Что-то мерцает в сундуке рядом...")
                .withStyle(ChatFormatting.GOLD), true));
        laterC(p, c, 160, () -> friendSay(p, "Everything was GOOD.", "Всё было ХОРОШО."));
        laterC(p, c, 220, () -> { glitch(p, 10); friendSay(p, "AND YOU ABANDONED ME!", "А ТЫ МЕНЯ БРОСИЛ!"); });
        laterC(p, c, 280, () -> { glitch(p, 20); friendSay(p, "I HATE YOU!", "Я НЕНАВИЖУ ТЕБЯ!"); });
        laterC(p, c, 320, () -> startCorridorChase(p, c, f));
        laterC(p, c, 360, () -> friendSay(p, "I WILL KILL YOU!", "Я УБЬЮ ТЕБЯ!"));
        laterC(p, c, 500, () -> friendSay(p, "I WILL KILL YOU!", "Я УБЬЮ ТЕБЯ!"));
    }

    private static void startCorridorChase(ServerPlayer p, Corridor c, FriendEntity f) {
        unfreeze(p);
        c.phase = 2;
        snd(p, "music_chase", 1f);
        snd(p, "portal_hum", 0.6f);
        DreamBuilder.placeCorridorPortal((ServerLevel) p.level());
        f.setChaseSpeed(CORRIDOR_FRIEND_BPS);
        f.setMode(FriendEntity.Mode.CHASE);
    }

    // ---------- white portal ----------
    public static void onPortal(ServerPlayer p) {
        UUID id = p.getUUID();
        Level lv = p.level();
        if (lv.dimension() == MINE) {
            if (!LOCK.add(id)) return;
            fade(p, 60); snd(p, "portal_hum", 1f);
            later(p, 30, () -> {
                clearFriends(p.server);
                data(p).putInt("stage", 2);
                startDream2(p, data(p));
                LOCK.remove(id);
            });
        } else if (lv.dimension() == CORRIDOR) {
            Corridor c = CORRIDORS.get(id);
            if (c == null || c.phase != 2 || !LOCK.add(id)) return;
            fade(p, 70); snd(p, "portal_hum", 1f);
            later(p, 35, () -> {
                data(p).putInt("stage", 3);
                wakeUp(p, false);
                LOCK.remove(id);
                later(p, 90, () -> p.sendSystemMessage(
                        Component.literal("To be continued... / Продолжение следует...").withStyle(ChatFormatting.GRAY)));
            });
        }
    }

    // ---------- the monster caught the player ----------
    public static void onCaught(ServerPlayer p, FriendEntity f) {
        UUID id = p.getUUID();
        if (!LOCK.add(id)) return;
        f.setMode(FriendEntity.Mode.STATIC);
        freeze(p, 80);
        ModNetwork.send(p, EffectPacket.jumpscare(1 + RNG.nextInt(2)));
        later(p, 60, () -> { wakeUp(p, true); LOCK.remove(id); });
    }

    // ---------- back to the real world ----------
    public static void wakeUp(ServerPlayer p, boolean caught) {
        UUID id = p.getUUID();
        BUSY.add(id);
        clearFriends(p.server);
        CORRIDORS.remove(id);
        unfreeze(p);
        CompoundTag d = data(p);
        boolean gotMemory = d.getBoolean("memory") || hasPhoto(p);
        if (d.contains("stash", Tag.TAG_LIST)) {
            p.getInventory().clearContent();
            p.getInventory().load(d.getList("stash", Tag.TAG_COMPOUND));
            d.remove("stash");
        }
        if (gotMemory) {   // the memory found in the dream stays with the player
            d.putBoolean("memory", true);
            if (!hasPhoto(p)) p.getInventory().add(new ItemStack(ModItems.OLD_PHOTO.get()));
        }
        p.getFoodData().setFoodLevel(d.contains("food") ? d.getInt("food") : 20);
        d.putInt("dream", 0);
        p.setHealth(p.getMaxHealth());
        ModNetwork.send(p, EffectPacket.stopSounds());
        fade(p, 50);

        ServerLevel target = null; BlockPos bed = null;
        if (d.contains("bed") && d.contains("bedDim")) {
            ResourceKey<Level> k = ResourceKey.create(Registries.DIMENSION, new ResourceLocation(d.getString("bedDim")));
            target = p.server.getLevel(k);
            bed = BlockPos.of(d.getLong("bed"));
        }
        if (target == null) { target = p.server.overworld(); bed = target.getSharedSpawnPos(); }
        p.teleportTo(target, bed.getX() + 0.5, bed.getY() + 0.6, bed.getZ() + 0.5, p.getYRot(), 0f);
        if (target.getBlockState(bed).getBlock() instanceof BedBlock) p.startSleeping(bed);
        // caught => cannot sleep during the next night
        if (caught) d.putLong("noSleepDay", target.getDayTime() / 24000L + 1L);
        later(p, 45, () -> { if (p.isSleeping()) p.stopSleepInBed(true, true); BUSY.remove(id); });
    }

    // ---------- the "memory" item ----------
    private static boolean hasPhoto(ServerPlayer p) {
        for (ItemStack st : p.getInventory().items) if (st.is(ModItems.OLD_PHOTO.get())) return true;
        return false;
    }

    /** Right click with the Old Photo. Works only in the dreams AFTER dream 2 (dream id >= 3). */
    public static boolean useMemory(ServerPlayer p) {
        if (data(p).getInt("dream") < 3) {
            p.displayClientMessage(Component.literal("The memory is too faint here... / Воспоминание здесь слишком тусклое...")
                    .withStyle(ChatFormatting.GRAY), true);
            return false;
        }
        ServerLevel l = (ServerLevel) p.level();
        List<FriendEntity> list = l.getEntitiesOfClass(FriendEntity.class, p.getBoundingBox().inflate(80.0));
        if (list.isEmpty()) return false;
        glitch(p, 20); snd(p, "friend_vanish", 1f);
        for (FriendEntity f : list) f.vanishTo(spotNear(l, p, f), 100);   // gone for 5 s, then appears nearby and chases again
        return true;
    }

    private static Vec3 spotNear(ServerLevel l, ServerPlayer p, FriendEntity f) {
        for (int i = 0; i < 60; i++) {
            double a = RNG.nextDouble() * Math.PI * 2, dist = 10 + RNG.nextDouble() * 8;
            BlockPos bp = BlockPos.containing(p.getX() + Math.cos(a) * dist, p.getY(), p.getZ() + Math.sin(a) * dist);
            if (l.getBlockState(bp).isAir() && l.getBlockState(bp.above()).isAir() && l.getBlockState(bp.below()).canOcclude())
                return new Vec3(bp.getX() + 0.5, bp.getY(), bp.getZ() + 0.5);
        }
        return f.position();
    }
}
