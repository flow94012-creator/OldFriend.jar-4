package com.oldfriend.registry;

import com.oldfriend.OldFriendMod;
import com.oldfriend.item.OldPhotoItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Rarity;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;

public class ModItems {
    public static final DeferredRegister<Item> ITEMS =
            DeferredRegister.create(ForgeRegistries.ITEMS, OldFriendMod.MODID);

    /** The "memory" item. Found in the chest in dream 2, works only in the following dreams. */
    public static final RegistryObject<Item> OLD_PHOTO = ITEMS.register("old_photo",
            () -> new OldPhotoItem(new Item.Properties().stacksTo(1).rarity(Rarity.EPIC)));
}
