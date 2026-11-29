package dev.lvstrng.argon.module.modules.combat;

import dev.lvstrng.argon.event.events.TickListener;
import dev.lvstrng.argon.module.Category;
import dev.lvstrng.argon.module.Module;
import dev.lvstrng.argon.module.WorldStateResettable;
import dev.lvstrng.argon.module.setting.BooleanSetting;
import dev.lvstrng.argon.module.setting.ModeSetting;
import dev.lvstrng.argon.module.setting.NumberSetting;
import dev.lvstrng.argon.utils.EncryptedString;
import dev.lvstrng.argon.utils.FakeInvScreen;
import dev.lvstrng.argon.utils.InventoryUtils;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;


public final class AutoInventoryTotem extends Module implements TickListener, WorldStateResettable {
	public enum Mode {
		Blatant, Random
	}

	private final ModeSetting<Mode> mode = new ModeSetting<>(EncryptedString.of("Mode"), Mode.Blatant, Mode.class)
			.setDescription(EncryptedString.of("Whether to randomize the toteming pattern or no"));
	private final NumberSetting delay = new NumberSetting(EncryptedString.of("Delay"), 0, 20, 0, 1);
	private final BooleanSetting hotbar = new BooleanSetting(EncryptedString.of("Hotbar"), true).setDescription(EncryptedString.of("Puts a totem in your hotbar as well, if enabled (Setting below will work if this is enabled)"));
	private final NumberSetting totemSlot = new NumberSetting(EncryptedString.of("Totem Slot"), 1, 9, 1, 1)
			.setDescription(EncryptedString.of("Your preferred totem slot"));
	private final BooleanSetting autoSwitch = new BooleanSetting(EncryptedString.of("Auto Switch"), false)
			.setDescription(EncryptedString.of("Switches to totem slot when going inside the inventory"));
	private final BooleanSetting forceTotem = new BooleanSetting(EncryptedString.of("Force Totem"), false).setDescription(EncryptedString.of("Puts the totem in the slot, regardless if its space is taken up by something else"));
	private final BooleanSetting autoOpen = new BooleanSetting(EncryptedString.of("Auto Open"), false)
			.setDescription(EncryptedString.of("Automatically opens and closes the inventory for you"));
	private final NumberSetting stayOpenFor = new NumberSetting(EncryptedString.of("Stay Open For"), 0, 20, 0, 1);

	int clock = -1;
	int closeClock = -1;

	private int borrowedSlot = -1;
	private int previousSlot = -1;
	private LocalPlayer switchingPlayer;

	public AutoInventoryTotem() {
		super(EncryptedString.of("Auto Inventory Totem"),
				EncryptedString.of("Automatically equips a totem in your offhand and main hand if empty"),
				-1,
				Category.COMBAT);
		addSettings(mode, delay, hotbar, totemSlot, autoSwitch, forceTotem, autoOpen, stayOpenFor);
	}

	@Override
	public void onEnable() {
		eventManager.add(TickListener.class, this);
		clock = -1;
		closeClock = -1;
		previousSlot = -1;
		switchingPlayer = null;
		super.onEnable();
	}

	@Override
	public void onDisable() {
		eventManager.remove(TickListener.class, this);
		resetRuntimeState();
		super.onDisable();
	}

	@Override
	public void resetWorldState() {
		resetRuntimeState();
	}

	@Override
	public void onTick() {
		if (mc.player == null || mc.gameMode == null) {
			restoreSelectedSlot();
			return;
		}

		if (autoOpen.getValue() && shouldOpenScreen())
			mc.gui.setScreen(new FakeInvScreen(mc.player));

		if (!(mc.gui.screen() instanceof InventoryScreen || mc.gui.screen() instanceof FakeInvScreen)) {
			restoreSelectedSlot();
			clock = -1;
			closeClock = -1;
			return;
		}

		if (clock == -1)
			clock = delay.getValueInt();

		if (closeClock == -1)
			closeClock = stayOpenFor.getValueInt();

		if (clock > 0)
			clock--;

		Inventory inventory = mc.player.getInventory();

		if (autoSwitch.getValue()) {
			if (previousSlot == -1) {
				previousSlot = inventory.getSelectedSlot();
				switchingPlayer = mc.player;
				borrowedSlot = totemSlot.getValueInt() - 1;
				InventoryUtils.setInvSlot(borrowedSlot);
			}
		} else restoreSelectedSlot();

		if (clock <= 0) {
			if (mc.player.getOffhandItem().getItem() != Items.TOTEM_OF_UNDYING) {
				int slot = mode.isMode(Mode.Blatant) ? InventoryUtils.findTotemSlot() : InventoryUtils.findRandomTotemSlot();

				if (slot != -1) {
					mc.gameMode.handleContainerInput(((InventoryScreen) mc.gui.screen()).getMenu().containerId,
							InventoryUtils.inventoryIndexToMenuSlot(slot), 40, ContainerInput.SWAP, mc.player);
					clock = delay.getValueInt();
					return;
				}
			}

			if(hotbar.getValue()) {
				ItemStack mainHand = inventory.getItem(totemSlot.getValueInt() - 1);
				if (mainHand.isEmpty() || forceTotem.getValue() && mainHand.getItem() != Items.TOTEM_OF_UNDYING) {
					int slot = mode.isMode(Mode.Blatant) ? InventoryUtils.findTotemSlot() : InventoryUtils.findRandomTotemSlot();

					if (slot != -1) {
						mc.gameMode.handleContainerInput(((InventoryScreen) mc.gui.screen()).getMenu().containerId,
								InventoryUtils.inventoryIndexToMenuSlot(slot), totemSlot.getValueInt() - 1, ContainerInput.SWAP, mc.player);
						clock = delay.getValueInt();
						return;
					}
				}
			}


			if (shouldCloseScreen() && autoOpen.getValue()) {
				if (closeClock != 0) {
					closeClock--;
					return;
				}

				mc.gui.screen().onClose();
				restoreSelectedSlot();
				closeClock = stayOpenFor.getValueInt();
			}
		}
	}

	private void restoreSelectedSlot() {
		if (previousSlot != -1 && mc.player != null && mc.player == switchingPlayer && mc.player.getInventory().getSelectedSlot() == borrowedSlot)
			InventoryUtils.setInvSlot(previousSlot);
		previousSlot = -1;
		switchingPlayer = null;
	}

	private void resetRuntimeState() {
		restoreSelectedSlot();
		clock = -1;
		closeClock = -1;
	}

	public boolean shouldCloseScreen() {
		if(hotbar.getValue())
			return (mc.player.getInventory().getItem(totemSlot.getValueInt() - 1).getItem() == Items.TOTEM_OF_UNDYING && mc.player.getOffhandItem().getItem() == Items.TOTEM_OF_UNDYING) && mc.gui.screen() instanceof FakeInvScreen;
		else return ( mc.player.getOffhandItem().getItem() == Items.TOTEM_OF_UNDYING) && mc.gui.screen() instanceof FakeInvScreen;
	}

	public boolean shouldOpenScreen() {
		if (mc.gui.screen() != null) return false;
		if(hotbar.getValue())
			return (mc.player.getOffhandItem().getItem() != Items.TOTEM_OF_UNDYING || mc.player.getInventory().getItem(totemSlot.getValueInt() - 1).getItem() != Items.TOTEM_OF_UNDYING)
					&& !(mc.gui.screen() instanceof FakeInvScreen) && InventoryUtils.countItemExceptHotbar(item -> item == Items.TOTEM_OF_UNDYING) != 0;
		else return (mc.player.getOffhandItem().getItem() != Items.TOTEM_OF_UNDYING && !(mc.gui.screen() instanceof FakeInvScreen) && InventoryUtils.countItemExceptHotbar(item -> item == Items.TOTEM_OF_UNDYING) != 0);
	}
}
