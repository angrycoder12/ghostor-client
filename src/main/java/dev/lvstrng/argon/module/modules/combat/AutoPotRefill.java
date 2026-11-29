package dev.lvstrng.argon.module.modules.combat;

import dev.lvstrng.argon.event.events.TickListener;
import dev.lvstrng.argon.mixin.HandledScreenMixin;
import dev.lvstrng.argon.module.Category;
import dev.lvstrng.argon.module.Module;
import dev.lvstrng.argon.module.setting.ModeSetting;
import dev.lvstrng.argon.module.setting.NumberSetting;
import dev.lvstrng.argon.utils.EncryptedString;
import dev.lvstrng.argon.utils.InventoryUtils;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;

public final class AutoPotRefill extends Module implements TickListener {
	public enum Mode {
		Auto, Hover
	}

	private final ModeSetting<Mode> mode = new ModeSetting<>(EncryptedString.of("Mode"), Mode.Auto, Mode.class);
	private final NumberSetting delay = new NumberSetting(EncryptedString.of("Delay"), 0, 10, 0, 1);

	private int clock;

	public AutoPotRefill() {
		super(EncryptedString.of("Auto Pot Refill"),
				EncryptedString.of("Refills your hotbar with potions"),
				-1,
				Category.COMBAT);
		addSettings(mode, delay);
	}

	@Override
	public void onEnable() {
		eventManager.add(TickListener.class, this);

		clock = 0;
		super.onEnable();
	}

	@Override
	public void onDisable() {
		eventManager.remove(TickListener.class, this);
		super.onDisable();
	}

	@Override
	public void onTick() {
		if (mc.player == null || mc.gameMode == null || !(mc.gui.screen() instanceof InventoryScreen inventoryScreen)) {
			clock = 0;
			return;
		}
		Inventory inventory = mc.player.getInventory();
		int menuSlot;
		if (mode.isMode(Mode.Hover)) {
			Slot hovered = ((HandledScreenMixin) inventoryScreen).getHoveredSlot();
			if (hovered == null || hovered.container != inventory || hovered.getContainerSlot() < 9
					|| hovered.getContainerSlot() > 35
					|| !InventoryUtils.isThatSplash(MobEffects.INSTANT_HEALTH.value(), 1, 1, hovered.getItem())) return;
			menuSlot = hovered.index;
		} else {
			int inventorySlot = InventoryUtils.findPot(MobEffects.INSTANT_HEALTH.value(), 1, 1);
			menuSlot = InventoryUtils.inventoryIndexToMenuSlot(inventorySlot);
		}
		if (menuSlot < 0) return;
		for (int hotbarSlot = 0; hotbarSlot < 9; hotbarSlot++) {
			if (!inventory.getItem(hotbarSlot).isEmpty()) continue;
			if (clock < delay.getValueInt()) {
				clock++;
				return;
			}
			mc.gameMode.handleContainerInput(inventoryScreen.getMenu().containerId, menuSlot,
					hotbarSlot, ContainerInput.SWAP, mc.player);
			clock = 0;
			return;
		}
	}
}
