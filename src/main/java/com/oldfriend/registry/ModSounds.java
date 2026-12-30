package com.oldfriend.registry;

import com.oldfriend.OldFriendMod;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;

public class ModSounds {
    public static final DeferredRegister<SoundEvent> SOUNDS =
            DeferredRegister.create(ForgeRegistries.SOUND_EVENTS, OldFriendMod.MODID);

    private static RegistryObject<SoundEvent> reg(String n) {
        return SOUNDS.register(n, () -> SoundEvent.createVariableRangeEvent(new ResourceLocation(OldFriendMod.MODID, n)));
    }

    public static final RegistryObject<SoundEvent> GLITCH = reg("glitch");
    public static final RegistryObject<SoundEvent> STATIC = reg("static");
    public static final RegistryObject<SoundEvent> FRIEND_APPEAR = reg("friend_appear");
    public static final RegistryObject<SoundEvent> FRIEND_VANISH = reg("friend_vanish");
    public static final RegistryObject<SoundEvent> SCREAM = reg("scream");
    public static final RegistryObject<SoundEvent> JUMPSCARE = reg("jumpscare");
    public static final RegistryObject<SoundEvent> AMBIENT_MINE = reg("ambient_mine");
    public static final RegistryObject<SoundEvent> MUSIC_CHASE = reg("music_chase");
    public static final RegistryObject<SoundEvent> GROWL = reg("growl");
    public static final RegistryObject<SoundEvent> PORTAL_HUM = reg("portal_hum");
}
