package dev.lvstrng.argon.module.modules.combat;

import dev.lvstrng.argon.event.events.TickListener;
import dev.lvstrng.argon.module.Category;
import dev.lvstrng.argon.module.Module;
import dev.lvstrng.argon.module.WorldStateResettable;
import dev.lvstrng.argon.module.setting.BooleanSetting;
import dev.lvstrng.argon.module.setting.NumberSetting;
import dev.lvstrng.argon.utils.EncryptedString;
import dev.lvstrng.argon.utils.InventoryUtils;
import net.minecraft.core.component.DataComponents;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.PiercingWeapon;
import net.minecraft.world.item.enchantment.ItemEnchantments;

/** One-shot use of the current 26.2 spear piercing/lunge action. */
public final class InstantLunge extends Module implements TickListener, WorldStateResettable {
	private final BooleanSetting restoreSlot = new BooleanSetting("Restore Slot", true);
	private final NumberSetting restoreDelay = new NumberSetting("Restore Delay", 0, 20, 2, 1)
			.visibleWhen(restoreSlot::getValue);
	private final BooleanSetting autoDisable = new BooleanSetting("Auto Disable", true);

	private int borrowedSlot = -1;
	private int previousSlot = -1;
	private int restoreTimer = -1;
	private boolean performed;

	public InstantLunge() {
		super(EncryptedString.of("Instant Lunge"),
				EncryptedString.of("Activates a Lunge-enchanted spear through the vanilla stab action"), -1,
				Category.SPEAR);
		addSettings(restoreSlot, restoreDelay, autoDisable);
	}

	@Override
	public void onEnable() {
		eventManager.add(TickListener.class, this);
		resetWorldState();
	}

	@Override
	public void onDisable() {
		eventManager.remove(TickListener.class, this);
		restorePreviousSlot();
		resetWorldState();
	}

	@Override
	public void onTick() {
		if (mc.player == null || mc.level == null || mc.gameMode == null) {
			if (autoDisable.getValue()) setEnabled(false);
			return;
		}
		if (performed) {
			if (restoreTimer > 0) {
				restoreTimer--;
				return;
			}
			restorePreviousSlot();
			if (autoDisable.getValue()) setEnabled(false);
			return;
		}
		if (mc.gui.screen() != null || mc.player.isUsingItem() || mc.player.getAbilities().flying
				|| (!mc.player.getAbilities().instabuild && mc.player.getFoodData().getFoodLevel() < 6)) return;

		int spearSlot = findBestLungeSpear();
		if (spearSlot < 0 || mc.gameMode.isSpectator() || !mc.player.isAlive() || mc.player.isHandsBusy()) return;
		ItemStack candidate = mc.player.getInventory().getItem(spearSlot);
		if (!candidate.isItemEnabled(mc.level.enabledFeatures()) || mc.player.cannotAttackWithItem(candidate, 0)) return;
		borrowedSlot = spearSlot;
		previousSlot = mc.player.getInventory().getSelectedSlot();
		if (spearSlot != previousSlot) InventoryUtils.setInvSlot(spearSlot);
		ItemStack spear = mc.player.getInventory().getItem(spearSlot);
		PiercingWeapon piercing = spear.get(DataComponents.PIERCING_WEAPON);
		if (piercing == null || mc.player.cannotAttackWithItem(spear, 0)) {
			restorePreviousSlot();
			return;
		}
		mc.gameMode.piercingAttack(piercing);
		mc.player.swing(InteractionHand.MAIN_HAND);
		performed = true;
		restoreTimer = restoreSlot.getValue() ? restoreDelay.getValueInt() : 0;
	}

	private int findBestLungeSpear() {
		int bestSlot = -1;
		int bestLevel = 0;
		for (int slot = 0; slot < 9; slot++) {
			ItemStack stack = mc.player.getInventory().getItem(slot);
			if (!stack.is(ItemTags.SPEARS) || stack.get(DataComponents.PIERCING_WEAPON) == null) continue;
			int level = enchantmentLevel(stack, "lunge");
			if (level <= bestLevel) continue;
			bestLevel = level;
			bestSlot = slot;
		}
		return bestSlot;
	}

	private static int enchantmentLevel(ItemStack stack, String path) {
		ItemEnchantments enchantments = stack.getOrDefault(DataComponents.ENCHANTMENTS, ItemEnchantments.EMPTY);
		for (var entry : enchantments.entrySet()) {
			var key = entry.getKey().unwrapKey();
			if (key.isPresent() && key.get().identifier().getPath().equals(path)) return entry.getIntValue();
		}
		return 0;
	}

	private void restorePreviousSlot() {
		if (!restoreSlot.getValue() || previousSlot < 0 || previousSlot > 8
				|| mc.player == null || mc.gameMode == null) return;
		if (mc.player.getInventory().getSelectedSlot() == borrowedSlot && borrowedSlot != previousSlot) InventoryUtils.setInvSlot(previousSlot);
		previousSlot = -1;
	}

	@Override
	public void resetWorldState() {
		restorePreviousSlot();
		previousSlot = -1;
		restoreTimer = -1;
		performed = false;
	}
}
