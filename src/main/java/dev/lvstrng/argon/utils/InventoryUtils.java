package dev.lvstrng.argon.utils;

import dev.lvstrng.argon.mixin.ClientPlayerInteractionManagerAccessor;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.*;
import net.minecraft.world.Container;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.SplashPotionItem;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.function.Predicate;

import static dev.lvstrng.argon.Argon.mc;

public final class InventoryUtils {

	public static void setInvSlot(int slot) {
		if (mc.player == null || mc.gameMode == null || slot < 0 || slot > 8) return;
		mc.player.getInventory().setSelectedSlot(slot);
		((ClientPlayerInteractionManagerAccessor) mc.gameMode).syncSlot();
	}

	public static boolean selectItemFromHotbar(Predicate<Item> item) {
		Inventory inv = mc.player.getInventory();

		for (int i = 0; i < 9; i++) {
			ItemStack itemStack = inv.getItem(i);
			if (!item.test(itemStack.getItem()))
				continue;

			setInvSlot(i);
			return true;
		}

		return false;
	}

	public static boolean selectItemFromHotbar(Item item) {
		return selectItemFromHotbar(i -> i == item);
	}

	public static boolean hasItemInHotbar(Predicate<Item> item) {
		Inventory inv = mc.player.getInventory();

		for (int i = 0; i < 9; i++) {
			ItemStack itemStack = inv.getItem(i);
			if (item.test(itemStack.getItem()))
				return true;
		}
		return false;
	}

	public static int countItem(Predicate<Item> item) {
		Inventory inv = mc.player.getInventory();

		int count = 0;

		for (int i = 0; i < 36; i++) {
			ItemStack itemStack = inv.getItem(i);
			if (item.test(itemStack.getItem()))
				count += itemStack.getCount();
		}

		return count;
	}

	public static int countItemExceptHotbar(Predicate<Item> item) {
		Inventory inv = mc.player.getInventory();

		int count = 0;

		for (int i = 9; i < 36; i++) {
			ItemStack itemStack = inv.getItem(i);
			if (item.test(itemStack.getItem()))
				count += itemStack.getCount();
		}

		return count;
	}

	public static int getSwordSlot() {
		Container playerInventory = mc.player.getInventory();

		for (int itemIndex = 0; itemIndex < 9; itemIndex++) {
			if (WorldUtils.isSword(playerInventory.getItem(itemIndex)))
				return itemIndex;
		}

		return -1;
	}

	public static boolean selectSword() {
		int itemIndex = getSwordSlot();

		if (itemIndex != -1) {
			InventoryUtils.setInvSlot(itemIndex);
			return true;
		} else return false;
	}

	public static int findSplash(MobEffect type, int duration, int amplifier) {
		Inventory inv = mc.player.getInventory();
		for (int i = 0; i < 9; i++) {
			if (isThatSplash(type, duration, amplifier, inv.getItem(i))) return i;
		}

		return -1;
	}

	public static boolean isThatSplash(MobEffect type, int duration, int amplifier, ItemStack itemStack) {
		if (!(itemStack.getItem() instanceof SplashPotionItem)) return false;
		var contents = itemStack.get(DataComponents.POTION_CONTENTS);
		if (contents == null) return false;
		for (MobEffectInstance effect : contents.getAllEffects()) {
			if (effect.getEffect().value() == type && effect.getAmplifier() == amplifier
					&& effect.getDuration() == duration) return true;
		}
		return false;
	}

	public static int findTotemSlot() {
		assert mc.player != null;
		Inventory inv = mc.player.getInventory();
		for (int index = 9; index < 36; index++) {
			if (inv.getItem(index).getItem() == Items.TOTEM_OF_UNDYING)
				return index;
		}
		return -1;
	}

	public static boolean selectAxe() {
		int itemIndex = getAxeSlot();

		if (itemIndex != -1) {
			setInvSlot(itemIndex);
			return true;
		} else return false;
	}

	public static int findRandomTotemSlot() {
		Inventory inventory = mc.player.getInventory();
		Random random = new Random();
		List<Integer> totemIndexes = new ArrayList<>();

		for(int i = 9; i < 36; i++) {
			if(inventory.getItem(i).getItem() == Items.TOTEM_OF_UNDYING)
				totemIndexes.add(i);
		}

		if(!totemIndexes.isEmpty()) {
			return totemIndexes.get(random.nextInt(totemIndexes.size()));
		} else return -1;
	}

	public static int findPot(MobEffect effect, int duration, int amplifier) {
		assert mc.player != null;
		Inventory inv = mc.player.getInventory();
		for (int index = 9; index < 36; index++)
			if (isThatSplash(effect, duration, amplifier, inv.getItem(index))) return index;

		return -1;
	}

	public static List<Integer> getEmptyHotbarSlots() {
		Inventory inventory = mc.player.getInventory();
		List<Integer> slots = new ArrayList<>();

		for (int i = 0; i < 9; i++) {
			if (inventory.getItem(i).isEmpty())
				slots.add(i);
			else if (slots.contains(i) && !inventory.getItem(i).isEmpty())
				slots.remove(i);
		}

		return slots;
	}

	public static int getAxeSlot() {
		Container playerInventory = mc.player.getInventory();

		for (int itemIndex = 0; itemIndex < 9; itemIndex++) {
			if (WorldUtils.isAxe(playerInventory.getItem(itemIndex)))
				return itemIndex;
		}

		return -1;
	}

	public static int countItem(Item item) {
		return countItem(i -> i == item);
	}

	/** Converts the player's inventory index to the active player-menu slot id. */
	public static int inventoryIndexToMenuSlot(int inventoryIndex) {
		if (inventoryIndex >= 0 && inventoryIndex < 9) return 36 + inventoryIndex;
		if (inventoryIndex >= 9 && inventoryIndex < 36) return inventoryIndex;
		return -1;
	}
}
