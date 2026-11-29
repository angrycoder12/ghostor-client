package dev.lvstrng.argon.module.modules.misc;

import dev.lvstrng.argon.event.events.TickListener;
import dev.lvstrng.argon.module.Category;
import dev.lvstrng.argon.module.Module;
import dev.lvstrng.argon.module.WorldStateResettable;
import dev.lvstrng.argon.module.setting.BooleanSetting;
import dev.lvstrng.argon.module.setting.NumberSetting;
import dev.lvstrng.argon.utils.EncryptedString;
import dev.lvstrng.argon.utils.InventoryUtils;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;

/** Refills partial hotbar stacks from matching main-inventory stacks. */
public final class Refill extends Module implements TickListener, WorldStateResettable {
	private final NumberSetting threshold = new NumberSetting("Refill At Or Below", 1, 63, 16, 1);
	private final NumberSetting delay = new NumberSetting("Delay", 0, 20, 2, 1);
	private final BooleanSetting matchComponents = new BooleanSetting("Match Components", true)
			.setDescription("Keeps potions and other component-bearing items from being mixed incorrectly");

	private int timer;

	public Refill() {
		super(EncryptedString.of("Refill"),
				EncryptedString.of("Refills partial hotbar stacks from your inventory"), -1,
				Category.MISC);
		addSettings(threshold, delay, matchComponents);
	}

	@Override
	public void onEnable() {
		eventManager.add(TickListener.class, this);
		timer = 0;
	}

	@Override
	public void onDisable() {
		eventManager.remove(TickListener.class, this);
		timer = 0;
	}

	@Override
	public void onTick() {
		if (mc.player == null || mc.gameMode == null || !(mc.gui.screen() instanceof InventoryScreen screen)) {
			timer = 0;
			return;
		}
		if (timer > 0) {
			timer--;
			return;
		}

		for (int hotbar = 0; hotbar < 9; hotbar++) {
			ItemStack destination = mc.player.getInventory().getItem(hotbar);
			if (destination.isEmpty() || destination.getMaxStackSize() <= 1
					|| destination.getCount() >= destination.getMaxStackSize()
					|| destination.getCount() > threshold.getValueInt()) continue;
			int source = findSource(destination);
			if (source < 0) continue;
			int sourceMenuSlot = InventoryUtils.inventoryIndexToMenuSlot(source);
			int destinationMenuSlot = InventoryUtils.inventoryIndexToMenuSlot(hotbar);
			if (sourceMenuSlot < 0 || destinationMenuSlot < 0) return;
			mc.gameMode.handleContainerInput(screen.getMenu().containerId,
					sourceMenuSlot, 0, ContainerInput.PICKUP, mc.player);
			mc.gameMode.handleContainerInput(screen.getMenu().containerId,
					destinationMenuSlot, 0, ContainerInput.PICKUP, mc.player);
			mc.gameMode.handleContainerInput(screen.getMenu().containerId,
					sourceMenuSlot, 0, ContainerInput.PICKUP, mc.player);
			timer = delay.getValueInt();
			return;
		}
	}

	private int findSource(ItemStack destination) {
		for (int slot = 9; slot < 36; slot++) {
			ItemStack source = mc.player.getInventory().getItem(slot);
			if (source.isEmpty()) continue;
			boolean matching = matchComponents.getValue()
					? ItemStack.isSameItemSameComponents(destination, source)
					: ItemStack.isSameItem(destination, source);
			if (matching) return slot;
		}
		return -1;
	}

	@Override
	public void resetWorldState() {
		timer = 0;
	}
}
